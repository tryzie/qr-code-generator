package com.eventdrop.services;

import com.eventdrop.config.AppConfig;
import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.storage.LocalStorage;
import com.eventdrop.utils.Params;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import org.opencv.core.*;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;
import org.opencv.objdetect.FaceDetectorYN;
import org.opencv.objdetect.FaceRecognizerSF;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * "Find photos of me": faces in each upload are detected with OpenCV YuNet and turned into 128-number SFace embeddings
 * (stored in like_media_faces). A guest's selfie is embedded the same way, in memory only, and compared by cosine similarity.
 *
 * Embeddings are biometric data: they exist only for events whose host switched face search on, are deleted with the
 * upload, and are all deleted when the host switches face search off.
 */
public final class FaceService {
    private static final String DETECTOR = "face_detection_yunet_2023mar.onnx";
    private static final String RECOGNIZER = "face_recognition_sface_2021dec.onnx";
    /** Detection runs at two resolutions: 1280px catches small faces in group shots, 640px catches close-ups and selfies. */
    private static final int[] WORK_SIZES = {1280, 640};

    public record Face(float[] embedding, int x, int y, int w, int h, float score) {}
    public record Match(long mediaId, double similarity) {}

    private static FaceDetectorYN detector;
    private static FaceRecognizerSF recognizer;
    private static String initError;

    private FaceService() {}

    public static boolean available() { return detector != null; }
    public static String initError() { return initError; }

    public static void init() {
        if (!AppConfig.faceSearchEnabled) return;
        Path det = AppConfig.faceModelsDir.resolve(DETECTOR);
        Path rec = AppConfig.faceModelsDir.resolve(RECOGNIZER);
        if (!Files.exists(det) || !Files.exists(rec)) {
            initError = "Face models missing in " + AppConfig.faceModelsDir + " - run scripts/download-face-models.sh";
            System.err.println("[faces] disabled: " + initError);
            return;
        }
        try {
            nu.pattern.OpenCV.loadLocally();
            detector = FaceDetectorYN.create(det.toString(), "", new Size(320, 320), 0.8f, 0.3f, 5000);
            recognizer = FaceRecognizerSF.create(rec.toString(), "");
            System.out.println("[faces] face search available (OpenCV " + Core.VERSION + ")");
        } catch (Throwable t) {
            detector = null;
            initError = "OpenCV could not start: " + t.getMessage();
            System.err.println("[faces] disabled: " + initError);
        }
    }

    // ------------------------------------------------------------------ detection
    public static List<Face> detect(Path imageFile) {
        Mat img = Imgcodecs.imread(imageFile.toString(), Imgcodecs.IMREAD_COLOR);
        try { return detect(img); } finally { img.release(); }
    }

    public static List<Face> detect(byte[] imageBytes) {
        MatOfByte buf = new MatOfByte(imageBytes);
        Mat img = Imgcodecs.imdecode(buf, Imgcodecs.IMREAD_COLOR);
        buf.release();
        try { return detect(img); } finally { img.release(); }
    }

    /** OpenCV's DNN objects are not thread-safe; everything goes through this lock. */
    private static synchronized List<Face> detect(Mat original) {
        if (!available()) throw new ApiException(503, "FACE_SEARCH_UNAVAILABLE", "Face search is not available on this server");
        if (original.empty()) throw ApiException.badRequest("That image could not be read");
        List<Face> all = new ArrayList<>();
        int maxSide = Math.max(original.cols(), original.rows());
        for (int workSize : WORK_SIZES) {
            if (workSize < WORK_SIZES[0] && maxSide <= workSize) break; // already covered by the first pass
            for (Face f : detectAt(original, workSize)) {
                boolean duplicate = all.stream().anyMatch(o -> iou(o, f) > 0.3);
                if (!duplicate) all.add(f);
            }
        }
        return all;
    }

    private static double iou(Face a, Face b) {
        int x1 = Math.max(a.x(), b.x()), y1 = Math.max(a.y(), b.y());
        int x2 = Math.min(a.x() + a.w(), b.x() + b.w()), y2 = Math.min(a.y() + a.h(), b.y() + b.h());
        double inter = Math.max(0, x2 - x1) * (double) Math.max(0, y2 - y1);
        double union = (double) a.w() * a.h() + (double) b.w() * b.h() - inter;
        return union <= 0 ? 0 : inter / union;
    }

    private static List<Face> detectAt(Mat original, int workSize) {
        double scale = Math.min(1.0, (double) workSize / Math.max(original.cols(), original.rows()));
        Mat img = original;
        if (scale < 1.0) {
            img = new Mat();
            Imgproc.resize(original, img, new Size(Math.round(original.cols() * scale), Math.round(original.rows() * scale)), 0, 0, Imgproc.INTER_AREA);
        }
        List<Face> out = new ArrayList<>();
        Mat faces = new Mat();
        try {
            detector.setInputSize(new Size(img.cols(), img.rows()));
            detector.detect(img, faces);
            int minPx = (int) Math.round(AppConfig.faceMinPx * Math.min(1.0, scale * 1.5));
            for (int i = 0; i < faces.rows(); i++) {
                Mat row = faces.row(i);
                float[] v = new float[15];
                row.get(0, 0, v);
                if (v[2] < minPx || v[3] < minPx) continue;
                Mat aligned = new Mat(), feature = new Mat();
                try {
                    recognizer.alignCrop(img, row, aligned);
                    recognizer.feature(aligned, feature);
                    float[] emb = new float[(int) feature.total()];
                    feature.get(0, 0, emb);
                    normalize(emb);
                    out.add(new Face(emb, (int) Math.round(v[0] / scale), (int) Math.round(v[1] / scale),
                            (int) Math.round(v[2] / scale), (int) Math.round(v[3] / scale), v[14]));
                } finally {
                    aligned.release();
                    feature.release();
                }
            }
        } finally {
            faces.release();
            if (img != original) img.release();
        }
        return out;
    }

    // ------------------------------------------------------------------ indexing worker
    public static void indexDue() {
        if (!available()) return;
        FlexicoreArrayList due = Db.list("""
                SELECT m.id, m.media_uid, m.event_id, m.display_path, m.local_path, m.mime_type
                FROM like_media m JOIN like_event_settings s ON s.event_id = m.event_id
                WHERE m.face_status = 'PENDING' AND m.status = 'ACTIVE' AND s.face_search_enabled = TRUE
                ORDER BY m.id LIMIT 20""");
        for (FlexicoreHashMap m : due) indexOne(m);
    }

    static void indexOne(FlexicoreHashMap m) {
        long id = Params.asLong(m.get("id"));
        try {
            Path src = sourceImage(m);
            if (src == null) {
                Db.exec("UPDATE like_media SET face_status = 'FAILED', face_count = 0 WHERE id = ?", id);
                return;
            }
            List<Face> faces = detect(src);
            Db.tx(() -> {
                Db.exec("DELETE FROM like_media_faces WHERE media_id = ?", id);
                for (Face f : faces) {
                    Db.exec("INSERT INTO like_media_faces (media_id, event_id, embedding, box_x, box_y, box_w, box_h, score) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                            id, m.get("event_id"), toBytes(f.embedding()), f.x(), f.y(), f.w(), f.h(),
                            new java.math.BigDecimal(String.format(Locale.ROOT, "%.4f", Math.min(0.9999, f.score()))));
                }
                Db.exec("UPDATE like_media SET face_status = 'DONE', face_count = ? WHERE id = ?", faces.size(), id);
                return null;
            });
        } catch (Exception e) {
            System.err.println("[faces] " + m.getStringValue("media_uid") + ": " + e.getMessage());
            Db.exec("UPDATE like_media SET face_status = 'FAILED' WHERE id = ?", id);
        }
    }

    /** The JPEG display copy (always exists for photos and is the poster frame for videos), else a JPEG/PNG original. */
    private static Path sourceImage(FlexicoreHashMap m) {
        String d = m.getStringValue("display_path");
        if (d != null && Files.exists(LocalStorage.resolve(d))) return LocalStorage.resolve(d);
        String lp = m.getStringValue("local_path");
        String mime = m.getStringValueOrIfNull("mime_type", "");
        if (lp != null && (mime.equals("image/jpeg") || mime.equals("image/png")) && Files.exists(LocalStorage.resolve(lp))) {
            return LocalStorage.resolve(lp);
        }
        return null;
    }

    public static int queueEvent(long eventId) {
        return Db.exec("UPDATE like_media SET face_status = 'PENDING' WHERE event_id = ? AND status = 'ACTIVE' AND face_status IN ('NONE', 'FAILED')", eventId);
    }

    /** Deletes every face embedding of the event. */
    public static int clearEvent(long eventId) {
        int n = Db.exec("DELETE FROM like_media_faces WHERE event_id = ?", eventId);
        Db.exec("UPDATE like_media SET face_status = 'NONE', face_count = NULL WHERE event_id = ?", eventId);
        return n;
    }

    // ------------------------------------------------------------------ search
    /**
     * Uploads in the event containing the person in {@code selfie}, best match first.
     * The selfie is only held in memory for the duration of this call.
     */
    public static List<Match> search(long eventId, byte[] selfie, boolean approvedOnly) {
        List<Face> faces = detect(selfie);
        if (faces.isEmpty()) throw new ApiException(422, "NO_FACE", "We couldn't find a face in that photo. Try a well-lit selfie looking at the camera.");
        Face probe = faces.stream().max(Comparator.comparingInt(f -> f.w() * f.h())).get();

        FlexicoreArrayList rows = Db.list("""
                SELECT f.media_id, f.embedding FROM like_media_faces f JOIN like_media m ON m.id = f.media_id
                WHERE f.event_id = ? AND m.status = 'ACTIVE'""" + (approvedOnly ? " AND m.moderation_status = 'APPROVED'" : ""), eventId);
        Map<Long, Double> best = new HashMap<>();
        for (FlexicoreHashMap r : rows) {
            double sim = dot(probe.embedding(), fromBytes((byte[]) r.get("embedding")));
            if (sim >= AppConfig.faceMatchThreshold) best.merge(Params.asLong(r.get("media_id")), sim, Math::max);
        }
        return best.entrySet().stream()
                .map(e -> new Match(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingDouble(Match::similarity).reversed())
                .limit(300)
                .toList();
    }

    // ------------------------------------------------------------------ vector helpers
    static void normalize(float[] v) {
        double n = 0;
        for (float x : v) n += x * x;
        n = Math.sqrt(n);
        if (n == 0) return;
        for (int i = 0; i < v.length; i++) v[i] /= (float) n;
    }

    static double dot(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < Math.min(a.length, b.length); i++) s += a[i] * b[i];
        return s;
    }

    static byte[] toBytes(float[] v) {
        ByteBuffer bb = ByteBuffer.allocate(v.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float f : v) bb.putFloat(f);
        return bb.array();
    }

    static float[] fromBytes(byte[] b) {
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        float[] v = new float[b.length / 4];
        for (int i = 0; i < v.length; i++) v[i] = bb.getFloat();
        return v;
    }
}
