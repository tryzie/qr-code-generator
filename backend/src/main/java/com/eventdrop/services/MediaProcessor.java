package com.eventdrop.services;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.MediaType;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import net.coobird.thumbnailator.Thumbnails;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Detects the real file type from its first bytes (never trusts the browser's MIME type), reads dimensions and
 * video duration, and generates JPEG thumbnails. ffmpeg/ffprobe are optional but needed for video
 * thumbnails/durations and for HEIC/WebP images.
 */
public final class MediaProcessor {
    private static boolean ffmpegAvailable;

    public record Detected(MediaType type, String mime, String ext) {}

    private MediaProcessor() {}

    public static void init() {
        ffmpegAvailable = run(List.of(AppConfig.ffprobePath, "-version"), 10) != null
                && run(List.of(AppConfig.ffmpegPath, "-version"), 10) != null;
        System.out.println("[media] ffmpeg " + (ffmpegAvailable ? "available" : "NOT found - video thumbnails/duration limits disabled"));
    }

    public static boolean ffmpegAvailable() { return ffmpegAvailable; }

    /** Returns null when the file is not a supported image/video. */
    public static Detected sniff(Path file) throws Exception {
        byte[] h = new byte[32];
        int n;
        try (InputStream in = Files.newInputStream(file)) { n = in.readNBytes(h, 0, h.length); }
        if (n < 12) return null;
        if ((h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF) return new Detected(MediaType.IMAGE, "image/jpeg", "jpg");
        if ((h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') return new Detected(MediaType.IMAGE, "image/png", "png");
        if (h[0] == 'G' && h[1] == 'I' && h[2] == 'F' && h[3] == '8') return new Detected(MediaType.IMAGE, "image/gif", "gif");
        if (h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F') {
            String kind = new String(h, 8, 4, StandardCharsets.US_ASCII);
            if (kind.equals("WEBP")) return new Detected(MediaType.IMAGE, "image/webp", "webp");
            if (kind.equals("AVI ")) return new Detected(MediaType.VIDEO, "video/x-msvideo", "avi");
        }
        if ((h[0] & 0xFF) == 0x1A && (h[1] & 0xFF) == 0x45 && (h[2] & 0xFF) == 0xDF && (h[3] & 0xFF) == 0xA3) {
            return new Detected(MediaType.VIDEO, "video/webm", "webm");
        }
        if (h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p') {
            String brand = new String(h, 8, 4, StandardCharsets.US_ASCII);
            switch (brand) {
                case "heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1" -> { return new Detected(MediaType.IMAGE, "image/heic", "heic"); }
                case "avif", "avis" -> { return new Detected(MediaType.IMAGE, "image/avif", "avif"); }
                case "qt  " -> { return new Detected(MediaType.VIDEO, "video/quicktime", "mov"); }
                case "3gp4", "3gp5", "3gp6", "3g2a" -> { return new Detected(MediaType.VIDEO, "video/3gpp", "3gp"); }
                default -> { return new Detected(MediaType.VIDEO, "video/mp4", "mp4"); }
            }
        }
        return null;
    }

    /** Media type guessed from a declared MIME type / filename, used for early checks before bytes arrive. */
    public static MediaType guessType(String mime, String filename) {
        String m = mime == null ? "" : mime.toLowerCase();
        if (m.startsWith("image/")) return MediaType.IMAGE;
        if (m.startsWith("video/")) return MediaType.VIDEO;
        String f = filename == null ? "" : filename.toLowerCase();
        if (f.matches(".*\\.(jpe?g|png|gif|webp|heic|heif|avif)$")) return MediaType.IMAGE;
        if (f.matches(".*\\.(mp4|m4v|mov|webm|3gp|avi|mkv)$")) return MediaType.VIDEO;
        return null;
    }

    /** {width, height, duration_seconds} - any may be null. */
    public static FlexicoreHashMap probe(Path file, Detected d) {
        FlexicoreHashMap out = new FlexicoreHashMap();
        if (d.type() == MediaType.IMAGE) {
            try (ImageInputStream iis = ImageIO.createImageInputStream(file.toFile())) {
                Iterator<ImageReader> readers = iis == null ? null : ImageIO.getImageReaders(iis);
                if (readers != null && readers.hasNext()) {
                    ImageReader r = readers.next();
                    try {
                        r.setInput(iis);
                        out.put("width", r.getWidth(0));
                        out.put("height", r.getHeight(0));
                        return out;
                    } finally {
                        r.dispose();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (!ffmpegAvailable) return out;
        String json = run(List.of(AppConfig.ffprobePath, "-v", "error", "-print_format", "json", "-show_format", "-show_streams", file.toString()), 60);
        if (json == null) return out;
        try {
            FlexicoreHashMap p = Utils.toHashMap(json);
            FlexicoreArrayList streams = p.getFlexicoreArrayList("streams");
            if (streams != null) {
                for (FlexicoreHashMap s : streams) {
                    if ("video".equals(s.getStringValue("codec_type"))) {
                        out.put("width", s.get("width"));
                        out.put("height", s.get("height"));
                        break;
                    }
                }
            }
            FlexicoreHashMap format = p.getFlexicoreHashMap("format");
            if (d.type() == MediaType.VIDEO && format != null && format.getStringValue("duration") != null) {
                out.put("duration_seconds", Double.parseDouble(format.getStringValue("duration")));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Writes a JPEG thumbnail. Returns false if none could be produced (the UI shows a placeholder). */
    public static boolean thumbnail(Path src, Detected d, Path dest) { return renderJpeg(src, d, dest, AppConfig.thumbnailSize); }

    /**
     * Writes the web/slideshow copy (longest side DISPLAY_SIZE, EXIF-rotated JPEG). Videos get a poster frame.
     * GIFs keep their original (animation), so this returns false for them and the original is served.
     */
    public static boolean display(Path src, Detected d, Path dest) {
        if ("image/gif".equals(d.mime())) return false;
        return renderJpeg(src, d, dest, AppConfig.displaySize);
    }

    private static boolean renderJpeg(Path src, Detected d, Path dest, int requested) {
        try {
            // never enlarge: a 900px photo keeps its 900px
            int size = requested;
            int[] dims = imageDims(src);
            if (dims != null) size = Math.max(16, Math.min(requested, Math.max(dims[0], dims[1])));
            Files.createDirectories(dest.getParent());
            if (d.type() == MediaType.IMAGE && !d.mime().equals("image/heic") && !d.mime().equals("image/avif")) {
                try {
                    BufferedImage img = Thumbnails.of(src.toFile()).size(size, size).useExifOrientation(true).asBufferedImage();
                    BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = rgb.createGraphics();
                    g.setColor(Color.WHITE);
                    g.fillRect(0, 0, img.getWidth(), img.getHeight());
                    g.drawImage(img, 0, 0, null);
                    g.dispose();
                    Thumbnails.of(rgb).scale(1.0).outputFormat("jpg").outputQuality(size > 1000 ? 0.86 : 0.82).toFile(dest.toFile());
                    return true;
                } catch (Exception e) {
                    // fall through to ffmpeg (e.g. WebP without an ImageIO plugin)
                }
            }
            if (!ffmpegAvailable) return false;
            String scale = "scale='min(" + size + ",iw)':'min(" + size + ",ih)':force_original_aspect_ratio=decrease";
            List<String> base = new ArrayList<>(List.of(AppConfig.ffmpegPath, "-y", "-loglevel", "error"));
            if (d.type() == MediaType.VIDEO) {
                for (String seek : new String[]{"1", "0"}) {
                    List<String> cmd = new ArrayList<>(base);
                    cmd.addAll(List.of("-ss", seek, "-i", src.toString(), "-frames:v", "1", "-vf", scale, "-q:v", "4", dest.toString()));
                    if (run(cmd, 120) != null && Files.exists(dest) && Files.size(dest) > 0) return true;
                }
                return false;
            }
            List<String> cmd = new ArrayList<>(base);
            cmd.addAll(List.of("-i", src.toString(), "-frames:v", "1", "-vf", scale, "-q:v", "4", dest.toString()));
            return run(cmd, 120) != null && Files.exists(dest) && Files.size(dest) > 0;
        } catch (Exception e) {
            System.err.println("[media] " + requested + "px render failed for " + src.getFileName() + ": " + e.getMessage());
            return false;
        }
    }

    /** Width/height from the image header without decoding pixels; null if ImageIO can't read the format. */
    private static int[] imageDims(Path file) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = iis == null ? null : ImageIO.getImageReaders(iis);
            if (readers == null || !readers.hasNext()) return null;
            ImageReader r = readers.next();
            try {
                r.setInput(iis);
                return new int[]{r.getWidth(0), r.getHeight(0)};
            } finally {
                r.dispose();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** Runs a command; stdout on exit 0, otherwise null. */
    private static String run(List<String> cmd, int timeoutSeconds) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(false).start();
            byte[] out = p.getInputStream().readAllBytes();
            p.getErrorStream().readAllBytes();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) { p.destroyForcibly(); return null; }
            return p.exitValue() == 0 ? new String(out, StandardCharsets.UTF_8) : null;
        } catch (Exception e) {
            return null;
        }
    }
}
