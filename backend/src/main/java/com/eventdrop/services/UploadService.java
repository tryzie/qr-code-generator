package com.eventdrop.services;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.MediaType;
import com.eventdrop.constants.AppConstants.WebhookEvent;
import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.storage.LocalStorage;
import com.eventdrop.utils.Params;
import com.eventdrop.utils.Results;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.*;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Resumable chunked uploads:
 *   1. init     -> limits checked up-front, returns upload_uid + chunk_size + total_chunks
 *   2. chunks   -> PUT each chunk (any order, retry-safe); GET status lists received chunks for resuming
 *   3. complete -> file assembled, real type sniffed, limits re-checked atomically, thumbnail made, media row created
 */
public final class UploadService {
    private UploadService() {}

    public static TransactionWrapper<FlexicoreHashMap> init(String token, String guestToken, FlexicoreHashMap body) {
        EventBundle b = EventBundle.byToken(token);
        FlexicoreHashMap guest = GuestService.requireGuest(b, guestToken);
        String blocked = b.uploadBlockedReason();
        if (blocked != null) return Results.fail(403, blocked);

        String filename = Utils.sanitizeFilename(Params.required(body, "filename", 500));
        Long size = Params.lng(body, "size");
        if (size == null || size <= 0) return Results.fail(400, "size is required");
        String mime = Params.str(body, "mime_type", 100);
        String caption = Params.asBool(b.settings().get("allow_captions")) ? Params.str(body, "caption", 500) : null;

        MediaType type = MediaProcessor.guessType(mime, filename);
        if (type == null) return Results.fail(415, "Only photos and videos can be uploaded");
        if (!b.allowedTypes().contains(type)) {
            return Results.fail(415, type == MediaType.VIDEO ? "This event only accepts photos" : "This event only accepts videos");
        }
        if (size > b.maxFileSize()) {
            return Results.fail(413, "\"" + filename + "\" is too large. The maximum is " + Utils.humanBytes(b.maxFileSize()) + ".");
        }
        checkQuotas(b, Params.asLong(guest.get("id")), size, true);

        int chunkSize = (int) AppConfig.chunkSize;
        int totalChunks = (int) ((size + chunkSize - 1) / chunkSize);
        String uid = Utils.uid("upl");
        LocalDateTime expires = Utils.nowUtc().plus(AppConfig.uploadSessionExpiry);
        Db.exec("""
                INSERT INTO like_uploads (upload_uid, event_id, guest_id, original_filename, declared_mime_type, total_bytes,
                                          chunk_size, total_chunks, caption, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                uid, b.id(), guest.get("id"), filename, mime, size, chunkSize, totalChunks, caption, expires);
        try { Files.createDirectories(LocalStorage.uploadDir(uid)); }
        catch (Exception e) { throw new IllegalStateException("Cannot create upload directory", e); }

        return Results.created(new FlexicoreHashMap()
                .putValue("upload_uid", uid)
                .putValue("chunk_size", chunkSize)
                .putValue("total_chunks", totalChunks)
                .putValue("expires_at", Utils.isoUtc(expires)));
    }

    public static TransactionWrapper<FlexicoreHashMap> status(String uploadUid, String guestToken) {
        FlexicoreHashMap u = loadUpload(uploadUid, guestToken);
        return Results.ok(new FlexicoreHashMap()
                .putValue("upload_uid", uploadUid)
                .putValue("status", u.get("status"))
                .putValue("chunk_size", u.get("chunk_size"))
                .putValue("total_chunks", u.get("total_chunks"))
                .putValue("received_chunks", receivedChunks(uploadUid, ((Number) u.get("total_chunks")).intValue())));
    }

    public static TransactionWrapper<FlexicoreHashMap> putChunk(String uploadUid, int index, String guestToken, InputStream in) throws Exception {
        FlexicoreHashMap u = loadUpload(uploadUid, guestToken);
        if (!"INITIATED".equals(u.getStringValue("status"))) return Results.fail(409, "This upload is " + u.getStringValue("status").toLowerCase());
        if (Utils.parseDateTime(u.get("expires_at")).isBefore(Utils.nowUtc())) return Results.fail(410, "Upload session expired. Please upload the file again.");
        int total = ((Number) u.get("total_chunks")).intValue();
        long chunk = ((Number) u.get("chunk_size")).longValue();
        long size = ((Number) u.get("total_bytes")).longValue();
        if (index < 0 || index >= total) return Results.fail(400, "Chunk index out of range");
        long expected = index < total - 1 ? chunk : size - chunk * (total - 1);

        Path dir = LocalStorage.uploadDir(uploadUid);
        Files.createDirectories(dir);
        Path tmp = dir.resolve(index + "." + Utils.randomCode(6) + ".tmp");
        long written = 0;
        try (OutputStream out = Files.newOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                written += n;
                if (written > expected) break;
                out.write(buf, 0, n);
            }
        }
        if (written != expected) {
            Files.deleteIfExists(tmp);
            return Results.fail(400, "Chunk " + index + " should be " + expected + " bytes but was " + (written > expected ? "larger" : written));
        }
        Files.move(tmp, dir.resolve(index + ".part"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return Results.ok(new FlexicoreHashMap().putValue("index", index).putValue("received", true));
    }

    public static TransactionWrapper<FlexicoreHashMap> complete(String uploadUid, String guestToken) throws Exception {
        FlexicoreHashMap u = loadUpload(uploadUid, guestToken);
        int total = ((Number) u.get("total_chunks")).intValue();
        List<Integer> have = receivedChunks(uploadUid, total);
        if (have.size() != total) return Results.fail(409, "Upload incomplete: " + have.size() + " of " + total + " chunks received");
        // claim the upload so a double "complete" cannot create two media rows
        if (Db.exec("UPDATE like_uploads SET status = 'COMPLETED' WHERE id = ? AND status = 'INITIATED'", u.get("id")) == 0) {
            return Results.fail(409, "This upload has already been completed");
        }

        long eventId = Params.asLong(u.get("event_id"));
        long guestId = Params.asLong(u.get("guest_id"));
        Path dir = LocalStorage.uploadDir(uploadUid);
        Path work = LocalStorage.workDir().resolve(uploadUid + ".bin");
        Path finalFile = null, thumb = null, display = null;
        try {
            EventBundle b = EventBundle.byId(eventId);
            String blocked = b.uploadBlockedReason();
            if (blocked != null) throw new ApiException(403, "UPLOADS_CLOSED", blocked);

            // 1. assemble + checksum
            Files.createDirectories(work.getParent());
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(work), sha)) {
                for (int i = 0; i < total; i++) Files.copy(dir.resolve(i + ".part"), out);
            }
            long size = Files.size(work);
            if (size != ((Number) u.get("total_bytes")).longValue()) throw ApiException.badRequest("Assembled file size does not match");
            String checksum = HexFormat.of().formatHex(sha.digest());

            // 2. real type
            MediaProcessor.Detected d = MediaProcessor.sniff(work);
            if (d == null) throw new ApiException(415, "UNSUPPORTED", "\"" + u.getStringValue("original_filename") + "\" is not a supported photo or video");
            if (!b.allowedTypes().contains(d.type())) {
                throw new ApiException(415, "UNSUPPORTED", d.type() == MediaType.VIDEO ? "This event only accepts photos" : "This event only accepts videos");
            }
            if (size > b.maxFileSize()) throw new ApiException(413, "TOO_LARGE", "File is larger than " + Utils.humanBytes(b.maxFileSize()));
            if (Params.asBool(b.settings().get("reject_duplicates"))
                    && Db.scalar("SELECT COUNT(*) FROM like_media WHERE event_id = ? AND checksum_sha256 = ? AND status = 'ACTIVE'", eventId, checksum) > 0) {
                throw new ApiException(409, "DUPLICATE", "\"" + u.getStringValue("original_filename") + "\" has already been uploaded to this event");
            }

            // 3. probe + duration limit
            FlexicoreHashMap meta = MediaProcessor.probe(work, d);
            Long maxSec = b.maxVideoSeconds();
            Object dur = meta.get("duration_seconds");
            if (d.type() == MediaType.VIDEO && maxSec != null && dur != null && ((Number) dur).doubleValue() > maxSec + 0.5) {
                throw new ApiException(422, "VIDEO_TOO_LONG", "Videos can be at most " + formatDuration(maxSec) + " long");
            }

            // 4. move into place + thumbnail
            String mediaUid = Utils.uid("med");
            finalFile = LocalStorage.mediaFile(eventId, mediaUid, d.ext());
            Files.createDirectories(finalFile.getParent());
            Files.move(work, finalFile, StandardCopyOption.REPLACE_EXISTING);
            thumb = LocalStorage.thumbFile(eventId, mediaUid);
            boolean hasThumb = MediaProcessor.thumbnail(finalFile, d, thumb);
            display = LocalStorage.displayFile(eventId, mediaUid);
            boolean hasDisplay = MediaProcessor.display(finalFile, d, display);

            // 5. limits re-checked under a row lock, then insert
            Long connId = Params.asLong(b.settings().get("storage_connection_id"));
            String provider = "LOCAL";
            if (connId != null) {
                FlexicoreHashMap c = Db.one("SELECT provider, status FROM like_storage_connections WHERE id = ?", connId);
                if (c != null && "ACTIVE".equals(c.getStringValue("status"))) provider = c.getStringValue("provider");
                else connId = null;
            }
            String moderation = "AUTO_APPROVE".equals(b.settings().getStringValue("moderation_mode")) ? "APPROVED" : "PENDING";
            final Long fConn = connId;
            final String fProvider = provider;
            final Path fFinal = finalFile;
            final boolean fThumb = hasThumb;
            final Path fThumbPath = thumb;
            final String fDisplay = hasDisplay ? LocalStorage.relativize(display) : null;
            final String aiStatus = b.aiTaggingOn() ? "PENDING" : "NONE";
            final String faceStatus = b.faceSearchOn() ? "PENDING" : "NONE";
            Db.tx(() -> {
                Db.one("SELECT id FROM like_events WHERE id = ? FOR UPDATE", eventId);
                checkQuotas(b, guestId, size, false);
                Db.exec("""
                        INSERT INTO like_media (media_uid, event_id, guest_id, media_type, mime_type, file_extension, original_filename,
                            size_bytes, checksum_sha256, width, height, duration_seconds, caption, local_path, thumbnail_path,
                            storage_provider, storage_connection_id, sync_status, moderation_status, display_path, ai_status, face_status)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        mediaUid, eventId, guestId, d.type(), d.mime(), d.ext(), u.get("original_filename"), size, checksum,
                        meta.get("width"), meta.get("height"), dur == null ? null : new java.math.BigDecimal(String.format("%.2f", ((Number) dur).doubleValue())),
                        u.get("caption"), LocalStorage.relativize(fFinal), fThumb ? LocalStorage.relativize(fThumbPath) : null,
                        fProvider, fConn, fConn == null ? "LOCAL" : "PENDING", moderation, fDisplay, aiStatus, faceStatus);
                return null;
            });
            LocalStorage.deleteQuietly(dir);

            FlexicoreHashMap media = MediaService.row(mediaUid);
            Map<String, Object> data = EventService.webhookData(b);
            data.put("media", MediaService.view(media, true, true, true));
            WebhookService.enqueue(b.tenantId(), WebhookEvent.MEDIA_UPLOADED, data);
            return Results.created(MediaService.view(media, false, true, Params.asBool(b.settings().get("allow_guest_download"))));
        } catch (Exception e) {
            String msg = e instanceof ApiException ? e.getMessage() : "Processing failed";
            Db.exec("UPDATE like_uploads SET status = 'FAILED', error_message = ? WHERE id = ?", msg, u.get("id"));
            Files.deleteIfExists(work);
            if (finalFile != null) Files.deleteIfExists(finalFile);
            if (thumb != null) Files.deleteIfExists(thumb);
            if (display != null) Files.deleteIfExists(display);
            LocalStorage.deleteQuietly(dir);
            throw e;
        }
    }

    public static TransactionWrapper<FlexicoreHashMap> abort(String uploadUid, String guestToken) {
        FlexicoreHashMap u = loadUpload(uploadUid, guestToken);
        Db.exec("UPDATE like_uploads SET status = 'ABORTED' WHERE id = ? AND status = 'INITIATED'", u.get("id"));
        LocalStorage.deleteQuietly(LocalStorage.uploadDir(uploadUid));
        return Results.ok(new FlexicoreHashMap().putValue("aborted", true));
    }

    /** Worker: abandon expired upload sessions and remove their chunks. */
    public static void cleanupExpired() {
        for (FlexicoreHashMap u : Db.list("SELECT id, upload_uid FROM like_uploads WHERE status = 'INITIATED' AND expires_at < NOW() LIMIT 500")) {
            Db.exec("UPDATE like_uploads SET status = 'ABORTED', error_message = 'expired' WHERE id = ?", u.get("id"));
            LocalStorage.deleteQuietly(LocalStorage.uploadDir(u.getStringValue("upload_uid")));
        }
    }

    // ------------------------------------------------------------------ helpers
    /**
     * Throws 422 if adding {@code size} bytes (one file) would exceed a per-guest, per-event or plan limit.
     * includePending counts other in-progress uploads so parallel uploads can't overshoot.
     */
    static void checkQuotas(EventBundle b, long guestId, long size, boolean includePending) {
        String pendingGuest = includePending
                ? " + (SELECT COUNT(*) FROM like_uploads WHERE guest_id = ? AND status = 'INITIATED' AND expires_at > NOW())" : "";
        String pendingGuestBytes = includePending
                ? " + (SELECT COALESCE(SUM(total_bytes),0) FROM like_uploads WHERE guest_id = ? AND status = 'INITIATED' AND expires_at > NOW())" : "";

        if (b.maxFilesPerGuest() != null || b.maxBytesPerGuest() != null) {
            List<Object> args = new ArrayList<>(List.of(guestId));
            if (includePending) args.add(guestId);
            args.add(guestId);
            if (includePending) args.add(guestId);
            FlexicoreHashMap g = Db.one("SELECT (SELECT COUNT(*) FROM like_media WHERE guest_id = ? AND status = 'ACTIVE')" + pendingGuest + " AS files, "
                    + "(SELECT COALESCE(SUM(size_bytes),0) FROM like_media WHERE guest_id = ? AND status = 'ACTIVE')" + pendingGuestBytes + " AS bytes", args.toArray());
            long files = Params.asLong(g.get("files"), 0), bytes = Params.asLong(g.get("bytes"), 0);
            if (b.maxFilesPerGuest() != null && files + 1 > b.maxFilesPerGuest()) {
                throw ApiException.limit("You've reached the limit of " + b.maxFilesPerGuest() + " uploads for this event");
            }
            if (b.maxBytesPerGuest() != null && bytes + size > b.maxBytesPerGuest()) {
                throw ApiException.limit("This would exceed your upload allowance of " + Utils.humanBytes(b.maxBytesPerGuest()));
            }
        }

        if (b.maxTotalFiles() != null || b.maxTotalBytes() != null) {
            String pe = includePending ? " + (SELECT COUNT(*) FROM like_uploads WHERE event_id = ? AND status = 'INITIATED' AND expires_at > NOW())" : "";
            String peb = includePending ? " + (SELECT COALESCE(SUM(total_bytes),0) FROM like_uploads WHERE event_id = ? AND status = 'INITIATED' AND expires_at > NOW())" : "";
            List<Object> args = new ArrayList<>(List.of(b.id()));
            if (includePending) args.add(b.id());
            args.add(b.id());
            if (includePending) args.add(b.id());
            FlexicoreHashMap e = Db.one("SELECT (SELECT COUNT(*) FROM like_media WHERE event_id = ? AND status = 'ACTIVE')" + pe + " AS files, "
                    + "(SELECT COALESCE(SUM(size_bytes),0) FROM like_media WHERE event_id = ? AND status = 'ACTIVE')" + peb + " AS bytes", args.toArray());
            if (b.maxTotalFiles() != null && Params.asLong(e.get("files"), 0) + 1 > b.maxTotalFiles()) {
                throw ApiException.limit("This event has reached its upload limit");
            }
            if (b.maxTotalBytes() != null && Params.asLong(e.get("bytes"), 0) + size > b.maxTotalBytes()) {
                throw ApiException.limit("This event has run out of storage space");
            }
        }

        Long planBytes = b.planStorageBytes();
        if (planBytes != null) {
            long used = UserService.storageUsed(b.ownerId());
            if (includePending) {
                used += Db.scalar("""
                        SELECT COALESCE(SUM(u.total_bytes),0) FROM like_uploads u JOIN like_events e ON e.id = u.event_id
                        WHERE e.user_id = ? AND u.status = 'INITIATED' AND u.expires_at > NOW()""", b.ownerId());
            }
            if (used + size > planBytes) throw ApiException.limit("This event has run out of storage space");
        }
    }

    private static FlexicoreHashMap loadUpload(String uploadUid, String guestToken) {
        FlexicoreHashMap u = Db.one("SELECT * FROM like_uploads WHERE upload_uid = ?", uploadUid);
        if (u == null) throw ApiException.notFound("Upload not found");
        if (guestToken == null) throw ApiException.unauthorized("Missing guest token");
        FlexicoreHashMap g = Db.one("SELECT id, status FROM like_guests WHERE token_hash = ?", Utils.sha256Hex(guestToken));
        if (g == null || !Params.asLong(g.get("id")).equals(Params.asLong(u.get("guest_id")))) throw ApiException.notFound("Upload not found");
        if ("BLOCKED".equals(g.getStringValue("status"))) throw ApiException.forbidden("You can no longer upload to this event");
        return u;
    }

    private static List<Integer> receivedChunks(String uploadUid, int total) {
        List<Integer> out = new ArrayList<>();
        Path dir = LocalStorage.uploadDir(uploadUid);
        for (int i = 0; i < total; i++) if (Files.exists(dir.resolve(i + ".part"))) out.add(i);
        return out;
    }

    private static String formatDuration(long seconds) {
        if (seconds < 60) return seconds + " seconds";
        long m = seconds / 60, s = seconds % 60;
        return m + " min" + (s == 0 ? "" : " " + s + " s");
    }
}
