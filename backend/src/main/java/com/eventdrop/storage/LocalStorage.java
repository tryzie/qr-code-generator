package com.eventdrop.storage;

import com.eventdrop.config.AppConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Layout under files_storage/ . All paths stored in the DB are relative to the storage root. */
public final class LocalStorage {
    private LocalStorage() {}

    public static Path root() { return AppConfig.storageRoot; }

    public static Path resolve(String relative) {
        Path p = root().resolve(relative).normalize();
        if (!p.startsWith(root())) throw new IllegalArgumentException("Path escapes storage root");
        return p;
    }

    public static String relativize(Path p) { return root().relativize(p.toAbsolutePath().normalize()).toString().replace('\\', '/'); }

    public static Path uploadDir(String uploadUid) { return root().resolve("tmp").resolve("uploads").resolve(uploadUid); }

    public static Path workDir() { return root().resolve("tmp").resolve("work"); }

    public static Path mediaFile(long eventId, String mediaUid, String ext) {
        return root().resolve("media").resolve(String.valueOf(eventId)).resolve(mediaUid + "." + ext);
    }

    public static Path thumbFile(long eventId, String mediaUid) {
        return root().resolve("thumbs").resolve(String.valueOf(eventId)).resolve(mediaUid + ".jpg");
    }

    public static Path displayFile(long eventId, String mediaUid) {
        return root().resolve("display").resolve(String.valueOf(eventId)).resolve(mediaUid + ".jpg");
    }

    public static void ensureLayout() throws IOException {
        for (String d : new String[]{"media", "thumbs", "display", "models", "tmp/uploads", "tmp/work", "logs", "keys"}) {
            Files.createDirectories(root().resolve(d));
        }
    }

    public static void deleteQuietly(Path p) {
        if (p == null) return;
        try {
            if (Files.isDirectory(p)) {
                try (var s = Files.walk(p)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(x -> x.toFile().delete());
                }
            } else {
                Files.deleteIfExists(p);
            }
        } catch (IOException ignored) {
        }
    }
}
