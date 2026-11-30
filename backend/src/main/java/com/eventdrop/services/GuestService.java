package com.eventdrop.services;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants;
import com.eventdrop.constants.AppConstants.WebhookEvent;
import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.http.Ctx;
import com.eventdrop.http.Principal;
import com.eventdrop.http.RateLimiter;
import com.eventdrop.messaging.EmailSender;
import com.eventdrop.messaging.SmsSender;
import com.eventdrop.utils.Params;
import com.eventdrop.utils.Results;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;
import org.mindrot.jbcrypt.BCrypt;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Guests are the people scanning the QR code. Depending on event settings they join anonymously, or must give
 * a name / email / phone, optionally verified with a one-time code (email or SMS).
 * A successful join returns a guest token, sent back on every guest call in the X-Guest-Token header.
 */
public final class GuestService {
    private GuestService() {}

    // ------------------------------------------------------------------ public event info
    public static TransactionWrapper<FlexicoreHashMap> publicEvent(String token, String guestToken) {
        EventBundle b = EventBundle.byToken(token);
        FlexicoreHashMap guest = guestToken == null ? null : findGuest(b, guestToken);
        FlexicoreHashMap e = b.event();
        FlexicoreHashMap s = b.settings();

        FlexicoreHashMap v = new FlexicoreHashMap()
                .putValue("event_code", e.get("event_code"))
                .putValue("title", e.get("title"))
                .putValue("description", e.get("description"))
                .putValue("venue", e.get("venue"))
                .putValue("starts_at", e.get("starts_at"))
                .putValue("ends_at", e.get("ends_at"))
                .putValue("welcome_message", e.get("welcome_message"))
                .putValue("theme_color", e.get("theme_color"))
                .putValue("host_name", b.owner().get("full_name"));
        v.put("identification", new FlexicoreHashMap()
                .putValue("status", s.get("guest_identification_status"))
                .putValue("fields", b.identificationActive() ? List.copyOf(b.identificationFields()) : List.of())
                .putValue("verification_method", b.verificationMethod()));
        v.put("requires_pin", b.hasPin());
        v.put("limits", new FlexicoreHashMap()
                .putValue("max_file_size_bytes", b.maxFileSize())
                .putValue("allowed_media_types", b.allowedTypes().stream().map(Enum::name).sorted().toList())
                .putValue("max_video_duration_seconds", b.maxVideoSeconds())
                .putValue("max_files_per_guest", b.maxFilesPerGuest())
                .putValue("max_bytes_per_guest", b.maxBytesPerGuest())
                .putValue("chunk_size", AppConfig.chunkSize));
        v.put("allow_captions", Params.asBool(s.get("allow_captions")));
        v.put("allow_guest_delete_own", Params.asBool(s.get("allow_guest_delete_own")));
        v.put("allow_guest_download", Params.asBool(s.get("allow_guest_download")));
        v.put("moderation_mode", s.get("moderation_mode"));
        v.put("upload_opens_at", s.get("upload_opens_at"));
        v.put("upload_closes_at", s.get("upload_closes_at"));
        String reason = b.uploadBlockedReason();
        v.put("accepting_uploads", reason == null);
        v.put("not_accepting_reason", reason);
        v.put("gallery", new FlexicoreHashMap()
                .putValue("visibility", s.get("gallery_visibility"))
                .putValue("available_from", s.get("gallery_available_from"))
                .putValue("open", b.galleryOpenFor(guest != null)));
        v.put("face_search", b.faceSearchOn());
        v.put("ai_tags", b.aiTaggingOn());
        v.put("guest", guest == null ? null : guestView(b, guest));
        return Results.ok(v);
    }

    // ------------------------------------------------------------------ join
    public static TransactionWrapper<FlexicoreHashMap> join(String token, FlexicoreHashMap body, Ctx ctx) {
        RateLimiter.check("join:" + ctx.ip(), 30);
        EventBundle b = EventBundle.byToken(token);
        String blocked = b.uploadBlockedReason();
        if (blocked != null && !b.galleryOpenFor(true)) return Results.fail(403, blocked);

        if (b.hasPin()) {
            String pin = Params.str(body, "pin", 50);
            RateLimiter.check("pin:" + ctx.ip() + ":" + b.id(), 10);
            if (pin == null || !BCrypt.checkpw(pin, b.settings().getStringValue("access_pin_hash"))) {
                return Results.fail(403, "Incorrect event PIN");
            }
        }

        Integer maxGuests = b.maxGuests();
        String name = null, email = null;
        Long phone = null;
        if (b.identificationActive()) {
            Set<String> fields = b.identificationFields();
            if (fields.contains("NAME")) name = required(body, "name", "Please enter your name");
            if (fields.contains("EMAIL")) {
                email = required(body, "email", "Please enter your email").toLowerCase();
                if (!Utils.isValidEmail(email)) return Results.fail(400, "Please enter a valid email address");
            }
            if (fields.contains("PHONE")) {
                phone = Utils.sanitizePhone(required(body, "phone", "Please enter your phone number"));
                if (phone == null) return Results.fail(400, "Please enter a valid phone number");
            }
        } else {
            name = Params.str(body, "name", 150); // optional nickname
        }

        String method = b.verificationMethod();
        if (!"NONE".equals(method)) {
            // verified identity: re-use the existing guest so their uploads follow them across devices
            FlexicoreHashMap existing = "EMAIL_OTP".equals(method)
                    ? Db.one("SELECT * FROM like_guests WHERE event_id = ? AND email = ? ORDER BY id LIMIT 1", b.id(), email)
                    : Db.one("SELECT * FROM like_guests WHERE event_id = ? AND phone_no = ? ORDER BY id LIMIT 1", b.id(), phone);
            if (existing != null && "BLOCKED".equals(existing.getStringValue("status"))) return Results.fail(403, "You can no longer upload to this event");
            long guestId;
            if (existing != null) {
                guestId = Params.asLong(existing.get("id"));
                if (name != null) Db.exec("UPDATE like_guests SET display_name = ? WHERE id = ?", name, guestId);
            } else {
                assertGuestCapacity(b, maxGuests);
                guestId = insertGuest(b, name, email, phone, AppConstants.GuestStatus.PENDING_VERIFICATION, ctx);
            }
            FlexicoreHashMap guest = Db.one("SELECT * FROM like_guests WHERE id = ?", guestId);
            sendOtp(b, guest, ctx);
            return Results.ok(new FlexicoreHashMap()
                    .putValue("verification_required", true)
                    .putValue("guest_uid", guest.get("guest_uid"))
                    .putValue("channel", "EMAIL_OTP".equals(method) ? "EMAIL" : "SMS")
                    .putValue("destination", "EMAIL_OTP".equals(method) ? maskEmail(email) : maskPhone(phone)));
        }

        assertGuestCapacity(b, maxGuests);
        long guestId = insertGuest(b, name, email, phone, AppConstants.GuestStatus.ACTIVE, ctx);
        return Results.ok(issueToken(b, guestId));
    }

    public static TransactionWrapper<FlexicoreHashMap> verify(String token, FlexicoreHashMap body, Ctx ctx) {
        EventBundle b = EventBundle.byToken(token);
        String guestUid = Params.required(body, "guest_uid", 40);
        String code = Params.required(body, "code", 12);
        RateLimiter.check("verify:" + ctx.ip(), 30);
        FlexicoreHashMap guest = Db.one("SELECT * FROM like_guests WHERE guest_uid = ? AND event_id = ?", guestUid, b.id());
        if (guest == null) return Results.fail(404, "Please start again");
        if ("BLOCKED".equals(guest.getStringValue("status"))) return Results.fail(403, "You can no longer upload to this event");

        FlexicoreHashMap otp = Db.one("""
                SELECT * FROM like_otps WHERE guest_id = ? AND consumed_at IS NULL ORDER BY id DESC LIMIT 1""", guest.get("id"));
        if (otp == null) return Results.fail(400, "No code was sent. Tap resend.");
        if (Utils.parseDateTime(otp.get("expires_at")).isBefore(Utils.nowUtc())) return Results.fail(400, "That code has expired. Tap resend.");
        int attempts = ((Number) otp.get("attempts")).intValue();
        if (attempts >= AppConfig.otpMaxAttempts) return Results.fail(429, "Too many attempts. Tap resend for a new code.");
        Db.exec("UPDATE like_otps SET attempts = attempts + 1 WHERE id = ?", otp.get("id"));
        if (!Utils.constantTimeEquals(otp.getStringValue("code_hash"), otpHash(guest, code.trim()))) {
            return Results.fail(400, "Incorrect code");
        }
        Db.exec("UPDATE like_otps SET consumed_at = NOW() WHERE id = ?", otp.get("id"));
        Db.exec("UPDATE like_guests SET is_verified = TRUE, status = 'ACTIVE' WHERE id = ?", guest.get("id"));
        return Results.ok(issueToken(b, Params.asLong(guest.get("id"))));
    }

    public static TransactionWrapper<FlexicoreHashMap> resendOtp(String token, FlexicoreHashMap body, Ctx ctx) {
        EventBundle b = EventBundle.byToken(token);
        FlexicoreHashMap guest = Db.one("SELECT * FROM like_guests WHERE guest_uid = ? AND event_id = ?",
                Params.required(body, "guest_uid", 40), b.id());
        if (guest == null) return Results.fail(404, "Please start again");
        if (Db.scalar("SELECT COUNT(*) FROM like_otps WHERE guest_id = ? AND date_created > NOW() - INTERVAL '30 seconds'", guest.get("id")) > 0) {
            return Results.fail(429, "Please wait 30 seconds before requesting another code");
        }
        sendOtp(b, guest, ctx);
        return Results.ok(new FlexicoreHashMap().putValue("sent", true));
    }

    public static TransactionWrapper<FlexicoreHashMap> me(String token, String guestToken) {
        EventBundle b = EventBundle.byToken(token);
        return Results.ok(guestView(b, requireGuest(b, guestToken)));
    }

    // ------------------------------------------------------------------ host side
    public static TransactionWrapper<FlexicoreHashMap> list(Principal p, long eventId, String q, int page, int size) {
        EventService.accessible(p, eventId);
        size = Results.pageSize(size);
        List<Object> args = new ArrayList<>(List.of(eventId));
        String where = " WHERE g.event_id = ?";
        if (q != null && !q.isBlank()) {
            where += " AND (g.display_name ILIKE ? OR g.email ILIKE ? OR CAST(g.phone_no AS TEXT) LIKE ?)";
            args.add("%" + q.trim() + "%"); args.add("%" + q.trim() + "%"); args.add("%" + q.trim() + "%");
        }
        long total = Db.scalar("SELECT COUNT(*) FROM like_guests g" + where, args.toArray());
        args.add(size); args.add((long) (Math.max(1, page) - 1) * size);
        FlexicoreArrayList rows = Db.list("""
                SELECT g.id, g.guest_uid, g.display_name, g.email, g.phone_no, g.is_verified, g.status, g.last_seen_at, g.date_created,
                       (SELECT COUNT(*) FROM like_media m WHERE m.guest_id = g.id AND m.status = 'ACTIVE') AS media_count,
                       (SELECT COALESCE(SUM(size_bytes), 0) FROM like_media m WHERE m.guest_id = g.id AND m.status = 'ACTIVE') AS total_bytes
                FROM like_guests g""" + where + " ORDER BY g.id DESC LIMIT ? OFFSET ?", args.toArray());
        return Results.ok(Results.page(rows, total, Math.max(1, page), size));
    }

    public static TransactionWrapper<FlexicoreHashMap> setBlocked(Principal p, long eventId, long guestId, boolean blocked, String ip) {
        EventService.accessible(p, eventId);
        int n = Db.exec("UPDATE like_guests SET status = ? WHERE id = ? AND event_id = ?",
                blocked ? "BLOCKED" : "ACTIVE", guestId, eventId);
        if (n == 0) return Results.fail(404, "Guest not found");
        if (blocked) Db.exec("UPDATE like_uploads SET status = 'ABORTED' WHERE guest_id = ? AND status = 'INITIATED'", guestId);
        AuditService.log(p, blocked ? "GUEST_BLOCKED" : "GUEST_UNBLOCKED", "guest", guestId, null, ip);
        return Results.ok(new FlexicoreHashMap().putValue("status", blocked ? "BLOCKED" : "ACTIVE"));
    }

    // ------------------------------------------------------------------ helpers
    /** Guest for the header token, or 401. Blocked guests get 403. */
    public static FlexicoreHashMap requireGuest(EventBundle b, String guestToken) {
        if (guestToken == null || guestToken.isBlank()) throw ApiException.unauthorized("Please join the event first");
        FlexicoreHashMap g = findGuest(b, guestToken);
        if (g == null) throw new ApiException(401, "GUEST_SESSION_INVALID", "Your session has ended. Please join again.");
        if ("BLOCKED".equals(g.getStringValue("status"))) throw ApiException.forbidden("You can no longer upload to this event");
        if (!"ACTIVE".equals(g.getStringValue("status"))) throw ApiException.forbidden("Please verify your details first");
        Db.exec("UPDATE like_guests SET last_seen_at = NOW() WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at < NOW() - INTERVAL '5 minutes')", g.get("id"));
        return g;
    }

    private static FlexicoreHashMap findGuest(EventBundle b, String guestToken) {
        return Db.one("SELECT * FROM like_guests WHERE token_hash = ? AND event_id = ?", Utils.sha256Hex(guestToken), b.id());
    }

    public static FlexicoreHashMap guestView(EventBundle b, FlexicoreHashMap g) {
        long guestId = Params.asLong(g.get("id"));
        FlexicoreHashMap usage = Db.one("""
                SELECT COUNT(*) AS files, COALESCE(SUM(size_bytes), 0) AS bytes
                FROM like_media WHERE guest_id = ? AND status = 'ACTIVE'""", guestId);
        Long maxFiles = b.maxFilesPerGuest(), maxBytes = b.maxBytesPerGuest();
        long files = Params.asLong(usage.get("files"), 0), bytes = Params.asLong(usage.get("bytes"), 0);
        return new FlexicoreHashMap()
                .putValue("guest_uid", g.get("guest_uid"))
                .putValue("display_name", g.get("display_name"))
                .putValue("is_verified", g.get("is_verified"))
                .putValue("status", g.get("status"))
                .putValue("uploaded_files", files)
                .putValue("uploaded_bytes", bytes)
                .putValue("remaining_files", maxFiles == null ? null : Math.max(0, maxFiles - files))
                .putValue("remaining_bytes", maxBytes == null ? null : Math.max(0, maxBytes - bytes));
    }

    private static void assertGuestCapacity(EventBundle b, Integer maxGuests) {
        if (maxGuests != null && Db.scalar("SELECT COUNT(*) FROM like_guests WHERE event_id = ?", b.id()) >= maxGuests) {
            throw ApiException.limit("This event has reached its maximum number of guests");
        }
    }

    private static long insertGuest(EventBundle b, String name, String email, Long phone, AppConstants.GuestStatus status, Ctx ctx) {
        FlexicoreHashMap row = Db.one("""
                INSERT INTO like_guests (event_id, guest_uid, display_name, email, phone_no, status, ip_address, user_agent, last_seen_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW()) RETURNING id""",
                b.id(), Utils.uid("gst"), name, email, phone, status, ctx.ip(), ctx.userAgent());
        long id = Params.asLong(row.get("id"));
        if (status == AppConstants.GuestStatus.ACTIVE) guestJoinedWebhook(b, id);
        return id;
    }

    private static FlexicoreHashMap issueToken(EventBundle b, long guestId) {
        String token = Utils.randomToken(32);
        Db.exec("UPDATE like_guests SET token_hash = ?, last_seen_at = NOW() WHERE id = ?", Utils.sha256Hex(token), guestId);
        FlexicoreHashMap g = Db.one("SELECT * FROM like_guests WHERE id = ?", guestId);
        if (Params.asBool(g.get("is_verified"))) guestJoinedWebhook(b, guestId);
        return new FlexicoreHashMap()
                .putValue("verification_required", false)
                .putValue("guest_token", token)
                .putValue("guest", guestView(b, g));
    }

    private static void guestJoinedWebhook(EventBundle b, long guestId) {
        FlexicoreHashMap g = Db.one("SELECT guest_uid, display_name, email, phone_no, is_verified FROM like_guests WHERE id = ?", guestId);
        Map<String, Object> data = EventService.webhookData(b);
        data.put("guest", g);
        WebhookService.enqueue(b.tenantId(), WebhookEvent.GUEST_JOINED, data);
    }

    private static void sendOtp(EventBundle b, FlexicoreHashMap guest, Ctx ctx) {
        RateLimiter.check("otp:" + ctx.ip(), 10);
        boolean email = "EMAIL_OTP".equals(b.verificationMethod());
        String destination = email ? guest.getStringValue("email") : guest.getStringValue("phone_no");
        RateLimiter.check("otp-dest:" + destination, 5);
        String code = Utils.randomDigits(AppConfig.otpLength);
        LocalDateTime expires = Utils.nowUtc().plusMinutes(AppConfig.otpExpiryMinutes);
        Db.exec("UPDATE like_otps SET consumed_at = NOW() WHERE guest_id = ? AND consumed_at IS NULL", guest.get("id"));
        Db.exec("INSERT INTO like_otps (guest_id, channel, destination, code_hash, expires_at) VALUES (?, ?, ?, ?, ?)",
                guest.get("id"), email ? "EMAIL" : "SMS", destination, otpHash(guest, code), expires);
        String msg = "Your code for " + b.title() + " is " + code + ". It expires in " + AppConfig.otpExpiryMinutes + " minutes.";
        try {
            if (email) {
                String html = "<div style=\"font-family:Arial,sans-serif\"><p>Your verification code for <b>"
                        + Utils.htmlEscape(b.title()) + "</b> is</p><p style=\"font-size:28px;letter-spacing:6px;font-weight:bold\">"
                        + code + "</p><p style=\"color:#666\">It expires in " + AppConfig.otpExpiryMinutes + " minutes.</p></div>";
                EmailSender.send(destination, "Your code for " + b.title(), msg, html);
            } else {
                SmsSender.send(Long.parseLong(destination), msg);
            }
        } catch (Exception e) {
            System.err.println("[otp] delivery failed: " + e.getMessage());
            throw new ApiException(502, "OTP_DELIVERY_FAILED", "We couldn't send your code. Please check your details and try again.");
        }
    }

    private static String otpHash(FlexicoreHashMap guest, String code) {
        return Utils.sha256Hex(guest.getStringValue("guest_uid") + ":" + code + ":" + AppConfig.jwtSecret);
    }

    private static String required(FlexicoreHashMap body, String k, String msg) {
        String v = Params.str(body, k, 150);
        if (v == null) throw ApiException.badRequest(msg);
        return v;
    }

    private static String maskEmail(String e) {
        int at = e.indexOf('@');
        return (at <= 2 ? e.charAt(0) + "***" : e.substring(0, 2) + "***") + e.substring(at);
    }

    private static String maskPhone(Long p) {
        String s = String.valueOf(p);
        return "+" + s.substring(0, Math.min(3, s.length())) + "******" + s.substring(Math.max(0, s.length() - 3));
    }
}
