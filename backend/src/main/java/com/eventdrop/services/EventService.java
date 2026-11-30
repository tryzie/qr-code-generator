package com.eventdrop.services;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.*;
import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.http.Auth;
import com.eventdrop.http.Principal;
import com.eventdrop.storage.LocalStorage;
import com.eventdrop.utils.Params;
import com.eventdrop.utils.Results;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;
import org.mindrot.jbcrypt.BCrypt;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

public final class EventService {
    private EventService() {}

    // ------------------------------------------------------------------ access
    /** Loads an event the caller may manage (admin: any, host: own, tenant: its own events). 404 otherwise. */
    public static EventBundle accessible(Principal p, long eventId) {
        EventBundle b = EventBundle.byId(eventId);
        boolean ok = p.isAdmin()
                || (p.isHost() && b.ownerId() == p.userId())
                || (p.isTenant() && p.tenantId().equals(b.tenantId()));
        if (!ok) throw ApiException.notFound("Event not found");
        return b;
    }

    // ------------------------------------------------------------------ queries
    public static TransactionWrapper<FlexicoreHashMap> list(Principal p, String status, Long userId, String q, String externalRef, int page, int size) {
        size = Results.pageSize(size);
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (p.isHost()) { where.append(" AND e.user_id = ?"); args.add(p.userId()); }
        if (p.isTenant()) { where.append(" AND e.tenant_id = ?"); args.add(p.tenantId()); }
        if (userId != null && !p.isHost()) { where.append(" AND e.user_id = ?"); args.add(userId); }
        if (status != null && !status.isBlank()) { where.append(" AND e.status = ?"); args.add(status.toUpperCase()); }
        else where.append(" AND e.status <> 'ARCHIVED'");
        if (q != null && !q.isBlank()) {
            where.append(" AND (e.title ILIKE ? OR e.event_code = ? OR e.venue ILIKE ?)");
            args.add("%" + q.trim() + "%"); args.add(q.trim().toUpperCase()); args.add("%" + q.trim() + "%");
        }
        if (externalRef != null) { where.append(" AND e.external_ref = ?"); args.add(externalRef); }

        long total = Db.scalar("SELECT COUNT(*) FROM like_events e" + where, args.toArray());
        args.add(size); args.add((long) (Math.max(1, page) - 1) * size);
        FlexicoreArrayList rows = Db.list("""
                SELECT e.id, e.user_id, e.tenant_id, e.external_ref, e.event_code, e.upload_token, e.title, e.venue,
                       e.starts_at, e.ends_at, e.theme_color, e.status, e.date_created,
                       u.full_name AS owner_name, u.email AS owner_email,
                       (SELECT COUNT(*) FROM like_media m WHERE m.event_id = e.id AND m.status = 'ACTIVE') AS media_count,
                       (SELECT COUNT(*) FROM like_media m WHERE m.event_id = e.id AND m.status = 'ACTIVE' AND m.moderation_status = 'PENDING') AS pending_count,
                       (SELECT COUNT(*) FROM like_guests g WHERE g.event_id = e.id) AS guest_count,
                       (SELECT COALESCE(SUM(size_bytes), 0) FROM like_media m WHERE m.event_id = e.id AND m.status = 'ACTIVE') AS total_bytes,
                       (SELECT MAX(m.media_uid) FROM like_media m WHERE m.event_id = e.id AND m.status = 'ACTIVE' AND m.media_type = 'IMAGE') AS cover_media_uid
                FROM like_events e JOIN like_users u ON u.id = e.user_id""" + where + " ORDER BY e.id DESC LIMIT ? OFFSET ?", args.toArray());
        for (FlexicoreHashMap r : rows) {
            r.put("upload_url", AppConfig.portalUrl() + "/u/" + r.getStringValue("upload_token"));
            String cover = r.getStringValue("cover_media_uid");
            r.put("cover_url", cover == null ? null : MediaService.signedFileUrl(cover, "thumb", false));
            r.remove("cover_media_uid");
        }
        return Results.ok(Results.page(rows, total, Math.max(1, page), size));
    }

    public static TransactionWrapper<FlexicoreHashMap> get(Principal p, long id) {
        return Results.ok(view(accessible(p, id)));
    }

    public static FlexicoreHashMap view(EventBundle b) {
        FlexicoreHashMap v = new FlexicoreHashMap().copyFrom(b.event());
        FlexicoreHashMap s = new FlexicoreHashMap().copyFrom(b.settings(), true, "access_pin_hash", "id", "event_id");
        s.put("has_access_pin", b.hasPin());
        s.put("guest_identification_fields", List.copyOf(b.identificationFields()));
        s.put("allowed_media_types", Arrays.stream(b.settings().getStringValueOrIfNull("allowed_media_types", "").split(","))
                .filter(x -> !x.isBlank()).toList());
        v.put("settings", s);

        FlexicoreHashMap limits = new FlexicoreHashMap()
                .putValue("max_file_size_bytes", b.maxFileSize())
                .putValue("allowed_media_types", b.allowedTypes().stream().map(Enum::name).sorted().toList())
                .putValue("max_guests", b.maxGuests())
                .putValue("plan_max_file_size_bytes", b.plan().get("max_file_size_bytes"))
                .putValue("plan_allow_video", b.plan().get("allow_video") == null || Params.asBool(b.plan().get("allow_video")))
                .putValue("plan_allow_cloud_storage", b.plan().get("allow_cloud_storage") == null || Params.asBool(b.plan().get("allow_cloud_storage")))
                .putValue("global_max_file_size_bytes", AppConfig.globalMaxFileSize);
        v.put("effective_limits", limits);

        v.put("owner", new FlexicoreHashMap()
                .putValue("id", b.owner().get("id"))
                .putValue("full_name", b.owner().get("full_name"))
                .putValue("email", b.owner().get("email"))
                .putValue("account_state", UserService.accountState(b.owner()))
                .putValue("account_valid_until", b.owner().get("account_valid_until")));

        Long connId = Params.asLong(b.settings().get("storage_connection_id"));
        FlexicoreHashMap storage = new FlexicoreHashMap().putValue("provider", "LOCAL");
        if (connId != null) {
            FlexicoreHashMap c = Db.one("SELECT id, provider, display_name, account_label, status FROM like_storage_connections WHERE id = ?", connId);
            if (c != null) storage = new FlexicoreHashMap().copyFrom(c).putValue("provider", c.get("provider"));
        }
        v.put("storage", storage);

        String reason = b.uploadBlockedReason();
        v.put("accepting_uploads", reason == null);
        v.put("not_accepting_reason", reason);
        v.put("links", new FlexicoreHashMap()
                .putValue("upload_url", b.uploadUrl())
                .putValue("embed_url", b.uploadUrl() + "?embed=1")
                .putValue("embed_html", "<iframe src=\"" + b.uploadUrl() + "?embed=1\" style=\"width:100%;height:720px;border:0\" allow=\"camera\"></iframe>")
                .putValue("slideshow_url", b.slideshowUrl()));
        v.put("features", new FlexicoreHashMap()
                .putValue("ai_tagging_available", AiTaggingService.available())
                .putValue("ai_tagging_note", AiTaggingService.available() ? null
                        : AppConfig.aiTaggingEnabled ? AiTaggingService.lastConfigError() : "AI tagging is switched off on this server (conf.xml AI_TAGGING).")
                .putValue("face_search_available", FaceService.available())
                .putValue("face_search_note", FaceService.available() ? null
                        : AppConfig.faceSearchEnabled ? FaceService.initError() : "Face search is switched off on this server (conf.xml FACE_SEARCH)."));
        v.remove("slideshow_token");
        v.put("stats", stats(b.id()));
        return v;
    }

    public static FlexicoreHashMap stats(long eventId) {
        FlexicoreHashMap s = Db.one("""
                SELECT COUNT(*) FILTER (WHERE status = 'ACTIVE') AS media,
                       COUNT(*) FILTER (WHERE status = 'ACTIVE' AND media_type = 'IMAGE') AS images,
                       COUNT(*) FILTER (WHERE status = 'ACTIVE' AND media_type = 'VIDEO') AS videos,
                       COUNT(*) FILTER (WHERE status = 'ACTIVE' AND moderation_status = 'PENDING') AS pending,
                       COUNT(*) FILTER (WHERE status = 'ACTIVE' AND moderation_status = 'APPROVED') AS approved,
                       COUNT(*) FILTER (WHERE status = 'ACTIVE' AND moderation_status = 'REJECTED') AS rejected,
                       COUNT(*) FILTER (WHERE status = 'ACTIVE' AND sync_status = 'FAILED') AS sync_failed,
                       COUNT(*) FILTER (WHERE status = 'ACTIVE' AND sync_status = 'PENDING') AS sync_pending,
                       COALESCE(SUM(size_bytes) FILTER (WHERE status = 'ACTIVE'), 0) AS total_bytes
                FROM like_media WHERE event_id = ?""", eventId);
        s.put("guests", Db.scalar("SELECT COUNT(*) FROM like_guests WHERE event_id = ?", eventId));
        s.put("guests_with_uploads", Db.scalar("SELECT COUNT(DISTINCT guest_id) FROM like_media WHERE event_id = ? AND status = 'ACTIVE'", eventId));
        return s;
    }

    // ------------------------------------------------------------------ commands
    public static TransactionWrapper<FlexicoreHashMap> create(Principal p, FlexicoreHashMap body, String ip) {
        long ownerId = resolveOwner(p, body);
        FlexicoreHashMap owner = Db.one("SELECT * FROM like_users WHERE id = ?", ownerId);
        Auth.assertAccountUsable(owner);
        FlexicoreHashMap plan = owner.get("plan_id") == null ? null : Db.one("SELECT * FROM like_plans WHERE id = ?", owner.get("plan_id"));
        Long maxEvents = plan == null ? null : Params.asLong(plan.get("max_events"));
        if (maxEvents != null && Db.scalar("SELECT COUNT(*) FROM like_events WHERE user_id = ? AND status <> 'ARCHIVED'", ownerId) >= maxEvents) {
            return Results.fail(422, "Plan limit reached: at most " + maxEvents + " events. Archive an event or upgrade the plan.");
        }

        String title = Params.required(body, "title", 200);
        Long tenantId = p.isTenant() ? p.tenantId() : Params.asLong(owner.get("tenant_id"));
        String externalRef = Params.str(body, "external_ref", 100);
        if (externalRef != null && tenantId != null
                && Db.scalar("SELECT COUNT(*) FROM like_events WHERE tenant_id = ? AND external_ref = ?", tenantId, externalRef) > 0) {
            return Results.fail(409, "An event with that external_ref already exists");
        }
        LocalDateTime starts = Params.dateTime(body, "starts_at");
        LocalDateTime ends = Params.dateTime(body, "ends_at");
        if (starts != null && ends != null && ends.isBefore(starts)) return Results.fail(400, "ends_at must be after starts_at");
        EventStatus status = Params.enumValue(body, "status", EventStatus.class);

        long id = Db.tx(() -> {
            FlexicoreHashMap row = Db.one("""
                    INSERT INTO like_events (user_id, tenant_id, external_ref, event_code, upload_token, slideshow_token, title, description, venue,
                                             starts_at, ends_at, welcome_message, theme_color, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
                    ownerId, tenantId, externalRef, uniqueEventCode(), Utils.randomToken(18), Utils.randomToken(24), title,
                    Params.str(body, "description", 5000), Params.str(body, "venue", 200), starts, ends,
                    Params.str(body, "welcome_message", 2000), color(Params.str(body, "theme_color")),
                    status == null ? EventStatus.ACTIVE : status);
            long eventId = Params.asLong(row.get("id"));
            long defaultMax = AppConfig.defaultMaxFileSize;
            Long planMax = plan == null ? null : Params.asLong(plan.get("max_file_size_bytes"));
            if (planMax != null) defaultMax = Math.min(defaultMax, planMax);
            boolean planVideo = plan == null || Params.asBool(plan.get("allow_video"));
            Db.exec("INSERT INTO like_event_settings (event_id, max_file_size_bytes, allowed_media_types) VALUES (?, ?, ?)",
                    eventId, defaultMax, planVideo ? "IMAGE,VIDEO" : "IMAGE");
            FlexicoreHashMap settings = body.getFlexicoreHashMap("settings");
            if (settings != null && !settings.isEmpty()) applySettings(EventBundle.byId(eventId), settings);
            return eventId;
        });

        EventBundle b = EventBundle.byId(id);
        AuditService.log(p, "EVENT_CREATED", "event", id, Map.of("title", title), ip);
        WebhookService.enqueue(b.tenantId(), WebhookEvent.EVENT_CREATED, webhookData(b));
        return Results.created(view(b));
    }

    public static TransactionWrapper<FlexicoreHashMap> update(Principal p, long id, FlexicoreHashMap body, String ip) {
        EventBundle b = accessible(p, id);
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (body.containsKey("title")) { sets.add("title = ?"); args.add(Params.required(body, "title", 200)); }
        if (body.containsKey("description")) { sets.add("description = ?"); args.add(Params.str(body, "description", 5000)); }
        if (body.containsKey("venue")) { sets.add("venue = ?"); args.add(Params.str(body, "venue", 200)); }
        if (body.containsKey("welcome_message")) { sets.add("welcome_message = ?"); args.add(Params.str(body, "welcome_message", 2000)); }
        if (body.containsKey("theme_color")) { sets.add("theme_color = ?"); args.add(color(Params.str(body, "theme_color"))); }
        if (body.containsKey("starts_at")) { sets.add("starts_at = ?"); args.add(Params.dateTime(body, "starts_at")); }
        if (body.containsKey("ends_at")) { sets.add("ends_at = ?"); args.add(Params.dateTime(body, "ends_at")); }
        if (body.containsKey("external_ref")) { sets.add("external_ref = ?"); args.add(Params.str(body, "external_ref", 100)); }
        Db.tx(() -> {
            if (!sets.isEmpty()) {
                args.add(id);
                Db.exec("UPDATE like_events SET " + String.join(", ", sets) + " WHERE id = ?", args.toArray());
                FlexicoreHashMap e = Db.one("SELECT starts_at, ends_at FROM like_events WHERE id = ?", id);
                LocalDateTime s = Utils.parseDateTime(e.get("starts_at")), en = Utils.parseDateTime(e.get("ends_at"));
                if (s != null && en != null && en.isBefore(s)) throw ApiException.badRequest("ends_at must be after starts_at");
            }
            FlexicoreHashMap settings = body.getFlexicoreHashMap("settings");
            if (settings != null && !settings.isEmpty()) applySettings(EventBundle.byId(id), settings);
            return null;
        });
        EventBundle updated = EventBundle.byId(id);
        AuditService.log(p, "EVENT_UPDATED", "event", id, null, ip);
        WebhookService.enqueue(b.tenantId(), WebhookEvent.EVENT_UPDATED, webhookData(updated));
        return Results.ok(view(updated));
    }

    public static TransactionWrapper<FlexicoreHashMap> updateSettings(Principal p, long id, FlexicoreHashMap body, String ip) {
        EventBundle b = accessible(p, id);
        Db.tx(() -> { applySettings(b, body); return null; });
        AuditService.log(p, "EVENT_SETTINGS_UPDATED", "event", id, new FlexicoreHashMap().copyFrom(body, true, "access_pin"), ip);
        EventBundle updated = EventBundle.byId(id);
        WebhookService.enqueue(b.tenantId(), WebhookEvent.EVENT_UPDATED, webhookData(updated));
        return Results.ok(view(updated));
    }

    public static TransactionWrapper<FlexicoreHashMap> setStatus(Principal p, long id, FlexicoreHashMap body, String ip) {
        EventBundle b = accessible(p, id);
        EventStatus status = Params.enumValue(body, "status", EventStatus.class);
        if (status == null) return Results.fail(400, "status is required");
        if (status != EventStatus.ARCHIVED && "ARCHIVED".equals(b.event().getStringValue("status"))) {
            FlexicoreHashMap plan = b.plan();
            Long maxEvents = Params.asLong(plan.get("max_events"));
            if (maxEvents != null && Db.scalar("SELECT COUNT(*) FROM like_events WHERE user_id = ? AND status <> 'ARCHIVED'", b.ownerId()) >= maxEvents) {
                return Results.fail(422, "Plan limit reached: at most " + maxEvents + " events.");
            }
        }
        Db.exec("UPDATE like_events SET status = ? WHERE id = ?", status, id);
        AuditService.log(p, "EVENT_STATUS_CHANGED", "event", id, Map.of("status", status.name()), ip);
        EventBundle updated = EventBundle.byId(id);
        WebhookService.enqueue(b.tenantId(), WebhookEvent.EVENT_STATUS_CHANGED, webhookData(updated));
        return Results.ok(view(updated));
    }

    /** Generates a new QR token. Old printed QR codes stop working. */
    public static TransactionWrapper<FlexicoreHashMap> rotateToken(Principal p, long id, String ip) {
        accessible(p, id);
        Db.exec("UPDATE like_events SET upload_token = ? WHERE id = ?", Utils.randomToken(18), id);
        AuditService.log(p, "EVENT_TOKEN_ROTATED", "event", id, null, ip);
        return Results.ok(view(EventBundle.byId(id)));
    }

    /** Generates a new slideshow link. Screens showing the old one stop updating. */
    public static TransactionWrapper<FlexicoreHashMap> rotateSlideshowToken(Principal p, long id, String ip) {
        accessible(p, id);
        Db.exec("UPDATE like_events SET slideshow_token = ? WHERE id = ?", Utils.randomToken(24), id);
        AuditService.log(p, "EVENT_SLIDESHOW_TOKEN_ROTATED", "event", id, null, ip);
        return Results.ok(view(EventBundle.byId(id)));
    }

    /** Permanently deletes the event, its guests and its local files. Copies already in cloud drives are kept. */
    public static TransactionWrapper<FlexicoreHashMap> purge(Principal p, long id, String ip) {
        EventBundle b = accessible(p, id);
        Db.tx(() -> {
            Db.exec("DELETE FROM like_media WHERE event_id = ?", id);
            Db.exec("DELETE FROM like_uploads WHERE event_id = ?", id);
            Db.exec("DELETE FROM like_guests WHERE event_id = ?", id);
            Db.exec("DELETE FROM like_events WHERE id = ?", id);
            return null;
        });
        LocalStorage.deleteQuietly(LocalStorage.root().resolve("media").resolve(String.valueOf(id)));
        LocalStorage.deleteQuietly(LocalStorage.root().resolve("thumbs").resolve(String.valueOf(id)));
        LocalStorage.deleteQuietly(LocalStorage.root().resolve("display").resolve(String.valueOf(id)));
        AuditService.log(p, "EVENT_PURGED", "event", id, Map.of("title", b.title()), ip);
        return Results.ok(new FlexicoreHashMap().putValue("deleted", true));
    }

    // ------------------------------------------------------------------ settings
    private static void applySettings(EventBundle b, FlexicoreHashMap s) {
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        FlexicoreHashMap plan = b.plan();
        FlexicoreHashMap current = b.settings();

        IdentificationStatus identStatus = Params.enumValue(s, "guest_identification_status", IdentificationStatus.class);
        if (identStatus != null) { sets.add("guest_identification_status = ?"); args.add(identStatus); }
        else identStatus = IdentificationStatus.valueOf(current.getStringValue("guest_identification_status"));

        Set<String> fields = b.identificationFields();
        if (s.containsKey("guest_identification_fields")) {
            Object raw = s.get("guest_identification_fields");
            Collection<?> list = raw instanceof Collection<?> c ? c : Arrays.asList(String.valueOf(raw == null ? "" : raw).split(","));
            fields = new LinkedHashSet<>();
            for (Object o : list) {
                String f = String.valueOf(o).trim().toUpperCase();
                if (f.isEmpty()) continue;
                try { IdentificationField.valueOf(f); }
                catch (IllegalArgumentException e) { throw ApiException.badRequest("Unknown identification field " + f + " (use NAME, EMAIL, PHONE)"); }
                fields.add(f);
            }
            sets.add("guest_identification_fields = ?"); args.add(String.join(",", fields));
        }
        if (identStatus == IdentificationStatus.ACTIVE && fields.isEmpty()) {
            throw ApiException.badRequest("Choose at least one identification field (NAME, EMAIL or PHONE)");
        }

        VerificationMethod vm = Params.enumValue(s, "guest_verification_method", VerificationMethod.class);
        if (vm != null) { sets.add("guest_verification_method = ?"); args.add(vm); }
        else vm = VerificationMethod.valueOf(current.getStringValueOrIfNull("guest_verification_method", "NONE"));
        if (identStatus == IdentificationStatus.ACTIVE) {
            if (vm == VerificationMethod.EMAIL_OTP && !fields.contains("EMAIL")) throw ApiException.badRequest("Email verification needs the EMAIL field");
            if (vm == VerificationMethod.SMS_OTP && !fields.contains("PHONE")) throw ApiException.badRequest("SMS verification needs the PHONE field");
        }

        if (s.containsKey("access_pin")) {
            String pin = Params.str(s, "access_pin", 20);
            if (pin != null && pin.length() < 4) throw ApiException.badRequest("access_pin must be 4-20 characters");
            sets.add("access_pin_hash = ?"); args.add(pin == null ? null : BCrypt.hashpw(pin, BCrypt.gensalt(10)));
        }

        enumSetting(s, "moderation_mode", ModerationMode.class, sets, args);
        enumSetting(s, "gallery_visibility", GalleryVisibility.class, sets, args);
        if (s.containsKey("gallery_available_from")) { sets.add("gallery_available_from = ?"); args.add(Params.dateTime(s, "gallery_available_from")); }

        for (String k : new String[]{"show_uploader_names", "allow_guest_download", "allow_guest_delete_own", "allow_captions", "reject_duplicates",
                "slideshow_show_qr", "slideshow_include_videos", "slideshow_show_captions", "ai_hold_flagged"}) {
            if (s.containsKey(k)) { sets.add(k + " = ?"); args.add(Boolean.TRUE.equals(Params.bool(s, k))); }
        }

        if (s.containsKey("allowed_media_types")) {
            Object raw = s.get("allowed_media_types");
            Collection<?> list = raw instanceof Collection<?> c ? c : Arrays.asList(String.valueOf(raw == null ? "" : raw).split(","));
            Set<String> types = new TreeSet<>();
            for (Object o : list) {
                String t = String.valueOf(o).trim().toUpperCase();
                if (t.isEmpty()) continue;
                try { MediaType.valueOf(t); }
                catch (IllegalArgumentException e) { throw ApiException.badRequest("Unknown media type " + t + " (use IMAGE, VIDEO)"); }
                types.add(t);
            }
            if (types.isEmpty()) throw ApiException.badRequest("Allow at least one media type");
            if (types.contains("VIDEO") && plan.get("allow_video") != null && !Params.asBool(plan.get("allow_video"))) {
                throw ApiException.limit("The host's plan does not allow videos");
            }
            sets.add("allowed_media_types = ?"); args.add(String.join(",", types));
        }

        if (s.containsKey("max_file_size_bytes")) {
            Long v = Params.limit(s, "max_file_size_bytes");
            long cap = AppConfig.globalMaxFileSize;
            Long planCap = Params.asLong(plan.get("max_file_size_bytes"));
            if (planCap != null) cap = Math.min(cap, planCap);
            if (v == null) v = Math.min(AppConfig.defaultMaxFileSize, cap);
            if (v > cap) throw ApiException.limit("max_file_size_bytes cannot exceed " + Utils.humanBytes(cap) + " (plan/global limit)");
            if (v < 1024) throw ApiException.badRequest("max_file_size_bytes is too small");
            sets.add("max_file_size_bytes = ?"); args.add(v);
        }
        for (String k : new String[]{"max_video_duration_seconds", "max_files_per_guest", "max_total_files", "max_guests"}) {
            if (s.containsKey(k)) {
                Integer v = Params.integer(s, k);
                if (v != null && v < 1) throw ApiException.badRequest(k + " must be at least 1 (leave empty for unlimited)");
                if (k.equals("max_guests") && v != null && plan.get("max_guests_per_event") != null
                        && v > Params.asLong(plan.get("max_guests_per_event"))) {
                    throw ApiException.limit("The host's plan allows at most " + plan.get("max_guests_per_event") + " guests per event");
                }
                sets.add(k + " = ?"); args.add(v);
            }
        }
        for (String k : new String[]{"max_bytes_per_guest", "max_total_bytes"}) {
            if (s.containsKey(k)) {
                Long v = Params.limit(s, k);
                if (v != null && v < 1) throw ApiException.badRequest(k + " must be positive (leave empty for unlimited)");
                sets.add(k + " = ?"); args.add(v);
            }
        }

        LocalDateTime opens = s.containsKey("upload_opens_at") ? Params.dateTime(s, "upload_opens_at") : Utils.parseDateTime(current.get("upload_opens_at"));
        LocalDateTime closes = s.containsKey("upload_closes_at") ? Params.dateTime(s, "upload_closes_at") : Utils.parseDateTime(current.get("upload_closes_at"));
        if (opens != null && closes != null && !closes.isAfter(opens)) throw ApiException.badRequest("upload_closes_at must be after upload_opens_at");
        if (s.containsKey("upload_opens_at")) { sets.add("upload_opens_at = ?"); args.add(opens); }
        if (s.containsKey("upload_closes_at")) { sets.add("upload_closes_at = ?"); args.add(closes); }

        if (s.containsKey("storage_connection_id")) {
            Long connId = Params.lng(s, "storage_connection_id");
            if (connId != null) {
                if (plan.get("allow_cloud_storage") != null && !Params.asBool(plan.get("allow_cloud_storage"))) {
                    throw ApiException.limit("The host's plan does not include cloud drive storage");
                }
                FlexicoreHashMap c = Db.one("SELECT user_id, status FROM like_storage_connections WHERE id = ?", connId);
                if (c == null || Params.asLong(c.get("user_id")) != b.ownerId()) throw ApiException.badRequest("Storage connection not found for the event owner");
                if (!"ACTIVE".equals(c.getStringValue("status"))) throw ApiException.badRequest("That storage connection is not active. Reconnect it first.");
            }
            sets.add("storage_connection_id = ?"); args.add(connId);
        }

        if (s.containsKey("slideshow_interval_seconds")) {
            Integer v = Params.integer(s, "slideshow_interval_seconds");
            if (v == null || v < 3 || v > 120) throw ApiException.badRequest("slideshow_interval_seconds must be between 3 and 120");
            sets.add("slideshow_interval_seconds = ?"); args.add(v);
        }

        boolean wasAi = Params.asBool(current.get("ai_tagging_enabled"));
        boolean wasFace = Params.asBool(current.get("face_search_enabled"));
        Boolean ai = s.containsKey("ai_tagging_enabled") ? Boolean.TRUE.equals(Params.bool(s, "ai_tagging_enabled")) : null;
        Boolean face = s.containsKey("face_search_enabled") ? Boolean.TRUE.equals(Params.bool(s, "face_search_enabled")) : null;
        if (Boolean.TRUE.equals(ai) && !wasAi && !AiTaggingService.available()) {
            throw new ApiException(400, "AI_TAGGING_UNAVAILABLE", "AI tagging isn't available on this server yet. Ask your administrator to configure it.");
        }
        if (Boolean.TRUE.equals(face) && !wasFace && !FaceService.available()) {
            throw new ApiException(400, "FACE_SEARCH_UNAVAILABLE", "Face search isn't available on this server yet. Ask your administrator to configure it.");
        }
        if (ai != null) { sets.add("ai_tagging_enabled = ?"); args.add(ai); }
        if (face != null) { sets.add("face_search_enabled = ?"); args.add(face); }

        if (sets.isEmpty()) return;
        args.add(b.id());
        Db.exec("UPDATE like_event_settings SET " + String.join(", ", sets) + " WHERE event_id = ?", args.toArray());

        if (Boolean.TRUE.equals(ai) && !wasAi) AiTaggingService.queueEvent(b.id());
        if (Boolean.TRUE.equals(face) && !wasFace) FaceService.queueEvent(b.id());
        if (Boolean.FALSE.equals(face) && wasFace) FaceService.clearEvent(b.id()); // biometric data goes with the setting
    }

    private static <E extends Enum<E>> void enumSetting(FlexicoreHashMap s, String k, Class<E> type, List<String> sets, List<Object> args) {
        if (!s.containsKey(k)) return;
        E v = Params.enumValue(s, k, type);
        if (v == null) throw ApiException.badRequest(k + " is required");
        sets.add(k + " = ?");
        args.add(v);
    }

    // ------------------------------------------------------------------ helpers
    private static long resolveOwner(Principal p, FlexicoreHashMap body) {
        if (p.isHost()) return p.userId();
        Long userId = Params.lng(body, "user_id");
        String hostRef = Params.str(body, "host_external_ref");
        if (p.isTenant()) {
            FlexicoreHashMap u = userId != null
                    ? Db.one("SELECT id FROM like_users WHERE id = ? AND tenant_id = ?", userId, p.tenantId())
                    : hostRef != null ? Db.one("SELECT id FROM like_users WHERE external_ref = ? AND tenant_id = ?", hostRef, p.tenantId()) : null;
            if (u == null) throw ApiException.badRequest("Provide user_id or host_external_ref of one of your hosts");
            return Params.asLong(u.get("id"));
        }
        if (userId == null) return p.userId();
        if (Db.scalar("SELECT COUNT(*) FROM like_users WHERE id = ?", userId) == 0) throw ApiException.badRequest("user_id not found");
        return userId;
    }

    private static String uniqueEventCode() {
        for (int i = 0; i < 20; i++) {
            String code = Utils.randomCode(6);
            if (Db.scalar("SELECT COUNT(*) FROM like_events WHERE event_code = ?", code) == 0) return code;
        }
        throw new IllegalStateException("Could not allocate an event code");
    }

    private static String color(String c) {
        if (c == null) return "#7c3aed";
        if (!c.matches("^#[0-9a-fA-F]{6}$")) throw ApiException.badRequest("theme_color must look like #7c3aed");
        return c.toLowerCase();
    }

    public static Map<String, Object> webhookData(EventBundle b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("event_id", b.id());
        m.put("external_ref", b.event().get("external_ref"));
        m.put("event_code", b.event().get("event_code"));
        m.put("title", b.title());
        m.put("status", b.event().get("status"));
        m.put("host_id", b.ownerId());
        m.put("host_external_ref", b.owner().get("external_ref"));
        m.put("upload_url", b.uploadUrl());
        return m;
    }

    public static String folderName(EventBundle b) {
        String t = b.title().replaceAll("[\\\\/:*?\"<>|#%]", " ").replaceAll("\\s+", " ").trim();
        if (t.length() > 60) t = t.substring(0, 60).trim();
        return t + " (" + b.event().getStringValue("event_code") + ")";
    }

    static Set<String> csv(String s) {
        return s == null ? Set.of() : Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).collect(Collectors.toSet());
    }
}
