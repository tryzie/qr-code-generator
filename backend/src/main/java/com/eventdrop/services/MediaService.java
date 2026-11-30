package com.eventdrop.services;

import com.eventdrop.constants.AppConstants.ModerationStatus;
import com.eventdrop.constants.AppConstants.WebhookEvent;
import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.http.Ctx;
import com.eventdrop.http.Principal;
import com.eventdrop.http.SignedUrls;
import com.eventdrop.storage.LocalStorage;
import com.eventdrop.storage.RemoteStream;
import com.eventdrop.utils.Params;
import com.eventdrop.utils.Results;
import com.eventdrop.utils.Utils;
import io.undertow.util.Headers;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class MediaService {
    private static final String MEDIA_SELECT = """
            SELECT m.*, g.guest_uid, g.display_name AS guest_name, g.email AS guest_email, g.phone_no AS guest_phone
            FROM like_media m LEFT JOIN like_guests g ON g.id = m.guest_id""";

    private MediaService() {}

    public static FlexicoreHashMap row(String mediaUid) {
        FlexicoreHashMap m = Db.one(MEDIA_SELECT + " WHERE m.media_uid = ?", mediaUid);
        if (m == null) throw ApiException.notFound("Media not found");
        return m;
    }

    public static String signedFileUrl(String mediaUid, String variant, boolean download) {
        String url = SignedUrls.sign("/v1/files/media/" + mediaUid + "/" + variant);
        return download ? url + "&dl=1" : url;
    }

    /** JSON for a media item. Hosts see uploader details and storage state; guests see what the event allows. */
    public static FlexicoreHashMap view(FlexicoreHashMap m, boolean hostView, boolean showUploader, boolean allowDownload) {
        String uid = m.getStringValue("media_uid");
        FlexicoreHashMap v = new FlexicoreHashMap()
                .putValue("media_uid", uid)
                .putValue("media_type", m.get("media_type"))
                .putValue("mime_type", m.get("mime_type"))
                .putValue("size_bytes", m.get("size_bytes"))
                .putValue("width", m.get("width"))
                .putValue("height", m.get("height"))
                .putValue("duration_seconds", m.get("duration_seconds"))
                .putValue("caption", m.get("caption"))
                .putValue("moderation_status", m.get("moderation_status"))
                .putValue("date_created", m.get("date_created"))
                .putValue("thumb_url", m.get("thumbnail_path") == null ? null : signedFileUrl(uid, "thumb", false))
                .putValue("display_url", signedFileUrl(uid, "display", false))
                .putValue("file_url", signedFileUrl(uid, "original", false))
                .putValue("download_url", allowDownload ? signedFileUrl(uid, "original", true) : null);
        if (showUploader || hostView) v.put("uploader_name", m.get("guest_name"));
        if (m.containsKey("tags")) v.put("tags", m.get("tags"));
        if (m.get("ai_description") != null) v.put("ai_description", m.get("ai_description"));
        if (hostView) {
            v.put("id", m.get("id"));
            v.put("original_filename", m.get("original_filename"));
            v.put("checksum_sha256", m.get("checksum_sha256"));
            v.put("guest", new FlexicoreHashMap()
                    .putValue("guest_uid", m.get("guest_uid"))
                    .putValue("display_name", m.get("guest_name"))
                    .putValue("email", m.get("guest_email"))
                    .putValue("phone_no", m.get("guest_phone")));
            v.put("storage_provider", m.get("storage_provider"));
            v.put("sync_status", m.get("sync_status"));
            v.put("sync_error", m.get("sync_error"));
            v.put("has_local_copy", m.get("local_path") != null);
            v.put("ai_status", m.get("ai_status"));
            v.put("ai_flagged", m.get("ai_flagged"));
            v.put("ai_flag_reason", m.get("ai_flag_reason"));
            v.put("face_count", m.get("face_count"));
        }
        return v;
    }

    /** Adds a "tags" list to each row (one query for the whole page). */
    static FlexicoreArrayList withTags(FlexicoreArrayList rows) {
        if (rows.isEmpty()) return rows;
        List<Object> ids = new ArrayList<>();
        Map<Long, FlexicoreHashMap> byId = new HashMap<>();
        for (FlexicoreHashMap r : rows) {
            ids.add(r.get("id"));
            byId.put(Params.asLong(r.get("id")), r);
            r.put("tags", new ArrayList<String>());
        }
        String in = String.join(",", Collections.nCopies(ids.size(), "?"));
        for (FlexicoreHashMap t : Db.list("SELECT media_id, tag FROM like_media_tags WHERE media_id IN (" + in + ") ORDER BY id", ids.toArray())) {
            FlexicoreHashMap r = byId.get(Params.asLong(t.get("media_id")));
            if (r != null) {
                @SuppressWarnings("unchecked") List<String> list = (List<String>) r.get("tags");
                list.add(t.getStringValue("tag"));
            }
        }
        return rows;
    }

    /** Tag counts for an event, most common first. */
    public static TransactionWrapper<FlexicoreArrayList> tags(long eventId, boolean approvedOnly) {
        return Db.select("SELECT t.tag, COUNT(*) AS count FROM like_media_tags t JOIN like_media m ON m.id = t.media_id"
                + " WHERE t.event_id = ? AND m.status = 'ACTIVE'" + (approvedOnly ? " AND m.moderation_status = 'APPROVED'" : "")
                + " GROUP BY t.tag ORDER BY count DESC, t.tag LIMIT 60", eventId);
    }

    // ------------------------------------------------------------------ host
    public static TransactionWrapper<FlexicoreHashMap> listForHost(Principal p, long eventId, Ctx ctx) {
        EventService.accessible(p, eventId);
        int size = Results.pageSize(ctx.queryInt("size", 40));
        int page = Math.max(1, ctx.queryInt("page", 1));
        List<Object> args = new ArrayList<>(List.of(eventId));
        StringBuilder where = new StringBuilder(" WHERE m.event_id = ? AND m.status = 'ACTIVE'");
        filter(where, args, "m.moderation_status", ctx.query("moderation_status"));
        filter(where, args, "m.media_type", ctx.query("media_type"));
        filter(where, args, "m.sync_status", ctx.query("sync_status"));
        filter(where, args, "g.guest_uid", ctx.query("guest_uid"));
        String tag = ctx.query("tag");
        if (tag != null && !tag.isBlank()) {
            where.append(" AND EXISTS (SELECT 1 FROM like_media_tags t WHERE t.media_id = m.id AND t.tag = ?)");
            args.add(tag.trim().toLowerCase());
        }
        String q = ctx.query("q");
        if (q != null && !q.isBlank()) {
            String like = "%" + q.trim() + "%";
            where.append(" AND (m.caption ILIKE ? OR m.ai_description ILIKE ? OR m.original_filename ILIKE ? OR g.display_name ILIKE ?"
                    + " OR EXISTS (SELECT 1 FROM like_media_tags t WHERE t.media_id = m.id AND t.tag ILIKE ?))");
            for (int i = 0; i < 5; i++) args.add(like);
        }
        if ("true".equals(ctx.query("flagged"))) where.append(" AND m.ai_flagged = TRUE");
        String since = ctx.query("since");
        if (since != null) { where.append(" AND m.date_created > ?"); args.add(Utils.parseDateTime(since)); }
        long total = Db.scalar("SELECT COUNT(*) FROM like_media m LEFT JOIN like_guests g ON g.id = m.guest_id" + where, args.toArray());
        String order = "oldest".equals(ctx.query("sort")) ? "m.id ASC" : "m.id DESC";
        args.add(size); args.add((long) (page - 1) * size);
        FlexicoreArrayList rows = withTags(Db.list(MEDIA_SELECT + where + " ORDER BY " + order + " LIMIT ? OFFSET ?", args.toArray()));
        FlexicoreArrayList items = new FlexicoreArrayList();
        for (FlexicoreHashMap r : rows) items.add(view(r, true, true, true));
        return Results.ok(Results.page(items, total, page, size));
    }

    private static void filter(StringBuilder where, List<Object> args, String col, String value) {
        if (value == null || value.isBlank()) return;
        where.append(" AND ").append(col).append(" = ?");
        args.add(col.equals("g.guest_uid") ? value : value.toUpperCase());
    }

    public static TransactionWrapper<FlexicoreHashMap> moderate(Principal p, long eventId, FlexicoreHashMap body, String ip) {
        EventBundle b = EventService.accessible(p, eventId);
        String action = Params.required(body, "action", 20).toUpperCase();
        ModerationStatus target = switch (action) {
            case "APPROVE" -> ModerationStatus.APPROVED;
            case "REJECT" -> ModerationStatus.REJECTED;
            case "RESET" -> ModerationStatus.PENDING;
            default -> throw ApiException.badRequest("action must be APPROVE, REJECT or RESET");
        };
        List<String> uids = uidList(body);
        if (Boolean.TRUE.equals(Params.bool(body, "all_pending"))) {
            uids = Db.list("SELECT media_uid FROM like_media WHERE event_id = ? AND status = 'ACTIVE' AND moderation_status = 'PENDING'", eventId)
                    .stream().map(r -> r.getStringValue("media_uid")).toList();
        }
        if (uids.isEmpty()) return Results.fail(400, "media_uids is required");
        int n = 0;
        List<FlexicoreHashMap> changed = new ArrayList<>();
        for (String uid : uids) {
            int c = Db.exec("UPDATE like_media SET moderation_status = ?, moderated_by = ?, moderated_at = NOW() WHERE media_uid = ? AND event_id = ? AND status = 'ACTIVE'",
                    target, p.userId(), uid, eventId);
            if (c > 0) { n++; changed.add(view(row(uid), true, true, true)); }
        }
        AuditService.log(p, "MEDIA_" + target.name(), "event", eventId, Map.of("count", n), ip);
        if (target != ModerationStatus.PENDING && !changed.isEmpty()) {
            Map<String, Object> data = EventService.webhookData(b);
            data.put("media", changed);
            WebhookService.enqueue(b.tenantId(), target == ModerationStatus.APPROVED ? WebhookEvent.MEDIA_APPROVED : WebhookEvent.MEDIA_REJECTED, data);
        }
        return Results.ok(new FlexicoreHashMap().putValue("updated", n).putValue("moderation_status", target));
    }

    public static TransactionWrapper<FlexicoreHashMap> delete(Principal p, long eventId, FlexicoreHashMap body, String ip) {
        EventBundle b = EventService.accessible(p, eventId);
        List<String> uids = uidList(body);
        if (uids.isEmpty()) return Results.fail(400, "media_uids is required");
        boolean fromCloud = !Boolean.FALSE.equals(Params.bool(body, "delete_from_cloud"));
        int n = 0;
        List<String> deleted = new ArrayList<>();
        for (String uid : uids) {
            FlexicoreHashMap m = Db.one("SELECT * FROM like_media WHERE media_uid = ? AND event_id = ? AND status = 'ACTIVE'", uid, eventId);
            if (m == null) continue;
            removeMedia(m, fromCloud);
            n++;
            deleted.add(uid);
        }
        AuditService.log(p, "MEDIA_DELETED", "event", eventId, Map.of("media_uids", deleted), ip);
        if (!deleted.isEmpty()) {
            Map<String, Object> data = EventService.webhookData(b);
            data.put("media_uids", deleted);
            WebhookService.enqueue(b.tenantId(), WebhookEvent.MEDIA_DELETED, data);
        }
        return Results.ok(new FlexicoreHashMap().putValue("deleted", n));
    }

    private static void removeMedia(FlexicoreHashMap m, boolean fromCloud) {
        Db.exec("UPDATE like_media SET status = 'DELETED' WHERE id = ?", m.get("id"));
        if (m.getStringValue("local_path") != null) LocalStorage.deleteQuietly(LocalStorage.resolve(m.getStringValue("local_path")));
        if (m.getStringValue("thumbnail_path") != null) LocalStorage.deleteQuietly(LocalStorage.resolve(m.getStringValue("thumbnail_path")));
        if (m.getStringValue("display_path") != null) LocalStorage.deleteQuietly(LocalStorage.resolve(m.getStringValue("display_path")));
        Db.exec("DELETE FROM like_media_faces WHERE media_id = ?", m.get("id"));
        if (fromCloud && m.getStringValue("remote_ref") != null) StorageService.deleteRemoteQuietly(m);
    }

    /** Signed ZIP download link (valid 1 hour) so the browser can download directly without auth headers. */
    public static TransactionWrapper<FlexicoreHashMap> zipLink(Principal p, long eventId, FlexicoreHashMap body) {
        EventService.accessible(p, eventId);
        String which = Params.str(body, "moderation_status");
        which = which == null ? "ALL" : which.toUpperCase();
        if (!Set.of("ALL", "APPROVED", "PENDING", "REJECTED").contains(which)) return Results.fail(400, "moderation_status must be ALL, APPROVED, PENDING or REJECTED");
        return Results.ok(new FlexicoreHashMap().putValue("url", SignedUrls.sign("/v1/files/zip/" + eventId + "/" + which, Duration.ofHours(1))));
    }

    // ------------------------------------------------------------------ guests
    public static TransactionWrapper<FlexicoreHashMap> gallery(String token, String guestToken, int page, int size) {
        return gallery(token, guestToken, page, size, null);
    }

    public static TransactionWrapper<FlexicoreHashMap> gallery(String token, String guestToken, int page, int size, String tag) {
        EventBundle b = EventBundle.byToken(token);
        FlexicoreHashMap guest = null;
        if (guestToken != null) {
            try { guest = GuestService.requireGuest(b, guestToken); } catch (ApiException ignored) { }
        }
        if (!b.galleryOpenFor(guest != null)) {
            return Results.fail(403, "HOST_ONLY".equals(b.settings().getStringValue("gallery_visibility"))
                    ? "The gallery for this event is private" : guest == null ? "Join the event to see the gallery" : "The gallery isn't open yet");
        }
        size = Results.pageSize(size);
        page = Math.max(1, page);
        String tagSql = tag == null || tag.isBlank() ? "" : " AND EXISTS (SELECT 1 FROM like_media_tags t WHERE t.media_id = m.id AND t.tag = ?)";
        List<Object> args = new ArrayList<>(List.of(b.id()));
        if (!tagSql.isEmpty()) args.add(tag.trim().toLowerCase());
        long total = Db.scalar("SELECT COUNT(*) FROM like_media m WHERE m.event_id = ? AND m.status = 'ACTIVE' AND m.moderation_status = 'APPROVED'" + tagSql, args.toArray());
        args.add(size);
        args.add((long) (page - 1) * size);
        FlexicoreArrayList rows = withTags(Db.list(MEDIA_SELECT + " WHERE m.event_id = ? AND m.status = 'ACTIVE' AND m.moderation_status = 'APPROVED'" + tagSql
                + " ORDER BY m.id DESC LIMIT ? OFFSET ?", args.toArray()));
        boolean names = Params.asBool(b.settings().get("show_uploader_names"));
        boolean dl = Params.asBool(b.settings().get("allow_guest_download"));
        FlexicoreArrayList items = new FlexicoreArrayList();
        for (FlexicoreHashMap r : rows) {
            FlexicoreHashMap v = view(r, false, names, dl);
            v.put("is_mine", guest != null && Objects.equals(r.get("guest_id"), guest.get("id")));
            items.add(v);
        }
        return Results.ok(Results.page(items, total, page, size));
    }

    public static TransactionWrapper<FlexicoreArrayList> myMedia(String token, String guestToken) {
        EventBundle b = EventBundle.byToken(token);
        FlexicoreHashMap guest = GuestService.requireGuest(b, guestToken);
        FlexicoreArrayList rows = Db.list(MEDIA_SELECT + " WHERE m.guest_id = ? AND m.status = 'ACTIVE' ORDER BY m.id DESC LIMIT 500", guest.get("id"));
        FlexicoreArrayList items = new FlexicoreArrayList();
        for (FlexicoreHashMap r : rows) {
            FlexicoreHashMap v = view(r, false, false, true);
            v.put("is_mine", true);
            items.add(v);
        }
        return Results.ok(items);
    }

    public static TransactionWrapper<FlexicoreHashMap> guestDelete(String token, String guestToken, String mediaUid) {
        EventBundle b = EventBundle.byToken(token);
        FlexicoreHashMap guest = GuestService.requireGuest(b, guestToken);
        if (!Params.asBool(b.settings().get("allow_guest_delete_own"))) return Results.fail(403, "Deleting uploads is turned off for this event");
        FlexicoreHashMap m = Db.one("SELECT * FROM like_media WHERE media_uid = ? AND event_id = ? AND guest_id = ? AND status = 'ACTIVE'",
                mediaUid, b.id(), guest.get("id"));
        if (m == null) return Results.fail(404, "Media not found");
        removeMedia(m, true);
        Map<String, Object> data = EventService.webhookData(b);
        data.put("media_uids", List.of(mediaUid));
        data.put("deleted_by", "GUEST");
        WebhookService.enqueue(b.tenantId(), WebhookEvent.MEDIA_DELETED, data);
        return Results.ok(new FlexicoreHashMap().putValue("deleted", true));
    }

    // ------------------------------------------------------------------ file serving
    public static void serveFile(Ctx ctx, String mediaUid, String variant) throws Exception {
        SignedUrls.verify("/v1/files/media/" + mediaUid + "/" + variant, ctx.query("exp"), ctx.query("sig"));
        FlexicoreHashMap m = Db.one("SELECT * FROM like_media WHERE media_uid = ? AND status = 'ACTIVE'", mediaUid);
        if (m == null) throw ApiException.notFound("Media not found");
        ctx.header("Cache-Control", "private, max-age=3600");

        if ("thumb".equals(variant)) {
            String tp = m.getStringValue("thumbnail_path");
            if (tp == null || !Files.exists(LocalStorage.resolve(tp))) throw ApiException.notFound("No thumbnail");
            serveLocal(ctx, LocalStorage.resolve(tp), "image/jpeg", null);
            return;
        }
        if ("display".equals(variant)) {
            Path display = ensureDisplay(m);
            if (display != null) {
                serveLocal(ctx, display, "image/jpeg", ctx.header("Range"));
                return;
            }
            if (!"IMAGE".equals(m.getStringValue("media_type"))) throw ApiException.notFound("No display copy");
            variant = "original"; // e.g. GIFs: the original doubles as the display copy
        }
        if (!"original".equals(variant)) throw ApiException.notFound("Unknown variant");
        String filename = downloadName(m);
        if ("1".equals(ctx.query("dl"))) ctx.setDisposition(filename, true);
        else ctx.setDisposition(filename, false);

        String lp = m.getStringValue("local_path");
        if (lp != null && Files.exists(LocalStorage.resolve(lp))) {
            serveLocal(ctx, LocalStorage.resolve(lp), m.getStringValue("mime_type"), ctx.header("Range"));
            return;
        }
        if (m.getStringValue("remote_ref") == null) throw ApiException.notFound("File is not available");
        RemoteStream rs = StorageService.openRemote(m, ctx.header("Range"));
        try (InputStream in = rs.body()) {
            ctx.ex.setStatusCode(rs.status() == 206 ? 206 : 200);
            ctx.ex.getResponseHeaders().put(Headers.CONTENT_TYPE, m.getStringValue("mime_type"));
            ctx.ex.getResponseHeaders().put(Headers.ACCEPT_RANGES, "bytes");
            if (rs.contentLength() >= 0) ctx.ex.getResponseHeaders().put(Headers.CONTENT_LENGTH, rs.contentLength());
            if (rs.contentRange() != null) ctx.ex.getResponseHeaders().put(Headers.CONTENT_RANGE, rs.contentRange());
            in.transferTo(ctx.outputStream());
        }
    }

    /** The display copy, generated on first request for uploads that predate it. Null if it can't be produced. */
    private static Path ensureDisplay(FlexicoreHashMap m) {
        String dp = m.getStringValue("display_path");
        if (dp != null && Files.exists(LocalStorage.resolve(dp))) return LocalStorage.resolve(dp);
        String lp = m.getStringValue("local_path");
        if (lp == null || !Files.exists(LocalStorage.resolve(lp))) return null;
        try {
            Path src = LocalStorage.resolve(lp);
            MediaProcessor.Detected d = MediaProcessor.sniff(src);
            if (d == null) return null;
            Path dest = LocalStorage.displayFile(Params.asLong(m.get("event_id")), m.getStringValue("media_uid"));
            if (!MediaProcessor.display(src, d, dest)) return null;
            Db.exec("UPDATE like_media SET display_path = ? WHERE id = ?", LocalStorage.relativize(dest), m.get("id"));
            return dest;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ slideshow
    /**
     * Feed for the venue slideshow. Without {@code afterId}: the latest 300 approved items (oldest first).
     * With it: only items newer than that id, so a screen can poll cheaply.
     */
    public static TransactionWrapper<FlexicoreHashMap> slideshow(String slideshowToken, Long afterId) {
        EventBundle b = EventBundle.bySlideshowToken(slideshowToken);
        FlexicoreHashMap s = b.settings();
        boolean videos = Params.asBool(s.get("slideshow_include_videos"));
        boolean names = Params.asBool(s.get("show_uploader_names"));
        boolean captions = Params.asBool(s.get("slideshow_show_captions"));
        String filter = " WHERE m.event_id = ? AND m.status = 'ACTIVE' AND m.moderation_status = 'APPROVED'" + (videos ? "" : " AND m.media_type = 'IMAGE'");
        FlexicoreArrayList rows;
        if (afterId == null) {
            rows = Db.list(MEDIA_SELECT + filter + " ORDER BY m.id DESC LIMIT 300", b.id());
            Collections.reverse(rows);
        } else {
            rows = Db.list(MEDIA_SELECT + filter + " AND m.id > ? ORDER BY m.id ASC LIMIT 100", b.id(), afterId);
        }
        FlexicoreArrayList items = new FlexicoreArrayList();
        long cursor = afterId == null ? 0 : afterId;
        for (FlexicoreHashMap r : rows) {
            long id = Params.asLong(r.get("id"));
            cursor = Math.max(cursor, id);
            String uid = r.getStringValue("media_uid");
            boolean video = "VIDEO".equals(r.getStringValue("media_type"));
            items.add(new FlexicoreHashMap()
                    .putValue("id", id)
                    .putValue("media_uid", uid)
                    .putValue("media_type", r.get("media_type"))
                    .putValue("display_url", signedFileUrl(uid, "display", false))
                    .putValue("file_url", video ? signedFileUrl(uid, "original", false) : null)
                    .putValue("duration_seconds", r.get("duration_seconds"))
                    .putValue("caption", captions ? r.get("caption") : null)
                    .putValue("uploader_name", names ? r.get("guest_name") : null)
                    .putValue("date_created", r.get("date_created")));
        }
        FlexicoreHashMap e = b.event();
        if (afterId == null) cursor = Math.max(cursor, Db.scalar("SELECT COALESCE(MAX(m.id), 0) FROM like_media m" + filter, b.id()));
        return Results.ok(new FlexicoreHashMap()
                .putValue("event", new FlexicoreHashMap()
                        .putValue("title", e.get("title"))
                        .putValue("venue", e.get("venue"))
                        .putValue("event_code", e.get("event_code"))
                        .putValue("theme_color", e.get("theme_color"))
                        .putValue("upload_url", b.uploadUrl())
                        .putValue("qr_url", com.eventdrop.config.AppConfig.restUrl() + "/v1/public/events/" + e.getStringValue("upload_token") + "/qr?format=svg")
                        .putValue("accepting_uploads", b.uploadBlockedReason() == null))
                .putValue("settings", new FlexicoreHashMap()
                        .putValue("interval_seconds", s.get("slideshow_interval_seconds"))
                        .putValue("show_qr", s.get("slideshow_show_qr"))
                        .putValue("include_videos", videos)
                        .putValue("show_names", names)
                        .putValue("show_captions", captions))
                .putValue("items", items)
                .putValue("cursor", cursor)
                .putValue("total", Db.scalar("SELECT COUNT(*) FROM like_media m" + filter, b.id())));
    }

    // ------------------------------------------------------------------ face search
    /** Guest "find photos of me": searches only what the guest may already see in the gallery. */
    public static TransactionWrapper<FlexicoreHashMap> guestFaceSearch(String token, String guestToken, byte[] selfie, boolean consent, String ip) {
        EventBundle b = EventBundle.byToken(token);
        if (!b.faceSearchOn()) return Results.fail(403, "Face search isn't turned on for this event");
        FlexicoreHashMap guest = null;
        if (guestToken != null) {
            try { guest = GuestService.requireGuest(b, guestToken); } catch (ApiException ignored) { }
        }
        if (!b.galleryOpenFor(guest != null)) return Results.fail(403, "Face search works once the gallery is open to you");
        if (!consent) return Results.fail(400, "Please agree to the use of your photo for this search");
        com.eventdrop.http.RateLimiter.check("face:" + ip, 10);
        List<FaceService.Match> matches = FaceService.search(b.id(), selfie, true);
        AuditService.log("GUEST", guest == null ? null : Params.asLong(guest.get("id")), "FACE_SEARCH", "event", b.id(),
                Map.of("matches", matches.size()), ip);
        boolean names = Params.asBool(b.settings().get("show_uploader_names"));
        boolean dl = Params.asBool(b.settings().get("allow_guest_download"));
        return Results.ok(faceResults(matches, false, names, dl, guest));
    }

    /** Host search across every upload, including ones waiting for review. */
    public static TransactionWrapper<FlexicoreHashMap> hostFaceSearch(Principal p, long eventId, byte[] image, String ip) {
        EventBundle b = EventService.accessible(p, eventId);
        if (!b.faceSearchOn()) return Results.fail(403, "Turn on face search in the event settings first");
        List<FaceService.Match> matches = FaceService.search(b.id(), image, false);
        AuditService.log(p, "FACE_SEARCH", "event", eventId, Map.of("matches", matches.size()), ip);
        return Results.ok(faceResults(matches, true, true, true, null));
    }

    private static FlexicoreHashMap faceResults(List<FaceService.Match> matches, boolean host, boolean names, boolean dl, FlexicoreHashMap guest) {
        FlexicoreArrayList items = new FlexicoreArrayList();
        if (!matches.isEmpty()) {
            Map<Long, Double> sim = new HashMap<>();
            for (FaceService.Match mm : matches) sim.put(mm.mediaId(), mm.similarity());
            String in = String.join(",", Collections.nCopies(sim.size(), "?"));
            FlexicoreArrayList rows = withTags(Db.list(MEDIA_SELECT + " WHERE m.id IN (" + in + ")", sim.keySet().toArray()));
            rows.sort(Comparator.comparingDouble((FlexicoreHashMap r) -> sim.get(Params.asLong(r.get("id")))).reversed());
            for (FlexicoreHashMap r : rows) {
                FlexicoreHashMap v = view(r, host, names, dl);
                v.put("similarity", Math.round(sim.get(Params.asLong(r.get("id"))) * 1000) / 1000.0);
                if (guest != null) v.put("is_mine", Objects.equals(r.get("guest_id"), guest.get("id")));
                items.add(v);
            }
        }
        return new FlexicoreHashMap().putValue("total", items.size()).putValue("items", items);
    }

    /** Local file with single-range support (needed for video seeking, especially on iOS Safari). */
    private static void serveLocal(Ctx ctx, Path file, String mime, String range) throws Exception {
        long len = Files.size(file);
        long start = 0, end = len - 1;
        boolean partial = false;
        if (range != null && range.startsWith("bytes=") && !range.contains(",")) {
            String[] parts = range.substring(6).split("-", -1);
            try {
                if (parts[0].isEmpty()) {
                    long suffix = Long.parseLong(parts[1]);
                    start = Math.max(0, len - suffix);
                } else {
                    start = Long.parseLong(parts[0]);
                    if (parts.length > 1 && !parts[1].isEmpty()) end = Math.min(Long.parseLong(parts[1]), len - 1);
                }
                partial = true;
            } catch (NumberFormatException ignored) { }
            if (partial && (start > end || start >= len)) {
                ctx.ex.setStatusCode(416);
                ctx.ex.getResponseHeaders().put(Headers.CONTENT_RANGE, "bytes */" + len);
                ctx.ex.endExchange();
                return;
            }
        }
        long count = end - start + 1;
        ctx.ex.setStatusCode(partial ? 206 : 200);
        ctx.ex.getResponseHeaders().put(Headers.CONTENT_TYPE, mime);
        ctx.ex.getResponseHeaders().put(Headers.ACCEPT_RANGES, "bytes");
        ctx.ex.getResponseHeaders().put(Headers.CONTENT_LENGTH, count);
        if (partial) ctx.ex.getResponseHeaders().put(Headers.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + len);
        if ("HEAD".equals(ctx.method())) { ctx.ex.endExchange(); return; }
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            OutputStream out = ctx.outputStream();
            var target = Channels.newChannel(out);
            long pos = start, remaining = count;
            while (remaining > 0) {
                long n = ch.transferTo(pos, Math.min(remaining, 1 << 20), target);
                if (n <= 0) break;
                pos += n;
                remaining -= n;
            }
            out.flush();
        }
    }

    public static void serveZip(Ctx ctx, long eventId, String which) throws Exception {
        SignedUrls.verify("/v1/files/zip/" + eventId + "/" + which, ctx.query("exp"), ctx.query("sig"));
        EventBundle b = EventBundle.byId(eventId);
        String sql = MEDIA_SELECT + " WHERE m.event_id = ? AND m.status = 'ACTIVE'" + ("ALL".equals(which) ? "" : " AND m.moderation_status = ?") + " ORDER BY m.id";
        FlexicoreArrayList rows = "ALL".equals(which) ? Db.list(sql, eventId) : Db.list(sql, eventId, which);

        String zipName = EventService.folderName(b).replaceAll("[^A-Za-z0-9 ()_-]", "") + ".zip";
        ctx.ex.setStatusCode(200);
        ctx.ex.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/zip");
        ctx.setDisposition(zipName, true);
        try (ZipOutputStream zip = new ZipOutputStream(ctx.outputStream())) {
            zip.setLevel(Deflater.NO_COMPRESSION); // photos/videos are already compressed
            StringBuilder manifest = new StringBuilder("file,media_uid,type,uploaded_at_utc,uploader,email,phone,caption,moderation_status,size_bytes\n");
            Set<String> used = new HashSet<>();
            for (FlexicoreHashMap m : rows) {
                String name = uniqueName(used, downloadName(m));
                try (InputStream in = openOriginal(m)) {
                    if (in == null) continue;
                    zip.putNextEntry(new ZipEntry(name));
                    in.transferTo(zip);
                    zip.closeEntry();
                } catch (Exception e) {
                    System.err.println("[zip] skipped " + m.getStringValue("media_uid") + ": " + e.getMessage());
                    continue;
                }
                manifest.append(csv(name)).append(',').append(m.getStringValue("media_uid")).append(',').append(m.getStringValue("media_type")).append(',')
                        .append(m.getStringValue("date_created")).append(',').append(csv(m.getStringValue("guest_name"))).append(',')
                        .append(csv(m.getStringValue("guest_email"))).append(',').append(csv(m.getStringValue("guest_phone"))).append(',')
                        .append(csv(m.getStringValue("caption"))).append(',').append(m.getStringValue("moderation_status")).append(',')
                        .append(m.getStringValue("size_bytes")).append('\n');
            }
            zip.putNextEntry(new ZipEntry("manifest.csv"));
            zip.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private static InputStream openOriginal(FlexicoreHashMap m) throws Exception {
        String lp = m.getStringValue("local_path");
        if (lp != null && Files.exists(LocalStorage.resolve(lp))) return Files.newInputStream(LocalStorage.resolve(lp));
        if (m.getStringValue("remote_ref") != null) return StorageService.openRemote(m, null).body();
        return null;
    }

    private static String downloadName(FlexicoreHashMap m) {
        String date = m.getStringValueOrIfNull("date_created", "").replace(":", "").replace("-", "").replace("T", "_").replace("Z", "");
        String who = m.getStringValue("guest_name") == null ? "guest" : Utils.sanitizeFilename(m.getStringValue("guest_name")).replace(' ', '_');
        return date + "_" + who + "_" + m.getStringValue("media_uid").substring(4, 10) + "." + m.getStringValue("file_extension");
    }

    private static String uniqueName(Set<String> used, String name) {
        String n = name;
        int i = 1;
        while (!used.add(n)) n = name.replaceFirst("(\\.[^.]+)$", "_" + (i++) + "$1");
        return n;
    }

    private static String csv(String s) {
        if (s == null) return "";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    @SuppressWarnings("unchecked")
    private static List<String> uidList(FlexicoreHashMap body) {
        Object raw = body.get("media_uids");
        if (raw instanceof List<?> l) return l.stream().map(String::valueOf).toList();
        if (raw instanceof String s && !s.isBlank()) return Arrays.stream(s.split(",")).map(String::trim).toList();
        return List.of();
    }
}
