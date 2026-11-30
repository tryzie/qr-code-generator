package com.eventdrop.services;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.MediaType;
import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.http.Auth;
import com.eventdrop.utils.Params;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** An event with its settings, owner and owner's plan, plus the effective limits derived from all of them. */
public record EventBundle(FlexicoreHashMap event, FlexicoreHashMap settings, FlexicoreHashMap owner, FlexicoreHashMap plan) {

    public static EventBundle byId(long id) {
        FlexicoreHashMap e = Db.one("SELECT * FROM like_events WHERE id = ?", id);
        if (e == null) throw ApiException.notFound("Event not found");
        return of(e);
    }

    public static EventBundle byToken(String token) {
        FlexicoreHashMap e = token == null ? null : Db.one("SELECT * FROM like_events WHERE upload_token = ? OR event_code = ?", token, token.toUpperCase());
        if (e == null || "ARCHIVED".equals(e.getStringValue("status"))) throw ApiException.notFound("Event not found. Check the QR code or link.");
        return of(e);
    }

    private static EventBundle of(FlexicoreHashMap e) {
        FlexicoreHashMap s = Db.one("SELECT * FROM like_event_settings WHERE event_id = ?", e.get("id"));
        FlexicoreHashMap o = Db.one("SELECT * FROM like_users WHERE id = ?", e.get("user_id"));
        FlexicoreHashMap p = o.get("plan_id") == null ? new FlexicoreHashMap() : Db.one("SELECT * FROM like_plans WHERE id = ?", o.get("plan_id"));
        return new EventBundle(e, s, o, p == null ? new FlexicoreHashMap() : p);
    }

    public long id() { return Params.asLong(event.get("id")); }
    public long ownerId() { return Params.asLong(event.get("user_id")); }
    public Long tenantId() { return Params.asLong(event.get("tenant_id")); }
    public String title() { return event.getStringValue("title"); }

    // ------------------------------------------------------------------ effective limits
    public long maxFileSize() {
        long v = Math.min(AppConfig.globalMaxFileSize, Params.asLong(settings.get("max_file_size_bytes"), AppConfig.defaultMaxFileSize));
        Long plan = Params.asLong(this.plan.get("max_file_size_bytes"));
        return plan == null ? v : Math.min(v, plan);
    }

    public Set<MediaType> allowedTypes() {
        Set<MediaType> set = Arrays.stream(settings.getStringValueOrIfNull("allowed_media_types", "IMAGE").split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).map(MediaType::valueOf).collect(Collectors.toSet());
        if (plan.get("allow_video") != null && !Params.asBool(plan.get("allow_video"))) set.remove(MediaType.VIDEO);
        return set;
    }

    public Integer maxGuests() {
        Long s = Params.asLong(settings.get("max_guests"));
        Long p = Params.asLong(plan.get("max_guests_per_event"));
        if (s == null) return p == null ? null : p.intValue();
        return (int) (p == null ? s : Math.min(s, p));
    }

    public Long maxVideoSeconds() { return Params.asLong(settings.get("max_video_duration_seconds")); }
    public Long maxFilesPerGuest() { return Params.asLong(settings.get("max_files_per_guest")); }
    public Long maxBytesPerGuest() { return Params.asLong(settings.get("max_bytes_per_guest")); }
    public Long maxTotalFiles() { return Params.asLong(settings.get("max_total_files")); }
    public Long maxTotalBytes() { return Params.asLong(settings.get("max_total_bytes")); }
    public Long planStorageBytes() { return Params.asLong(plan.get("max_storage_bytes")); }

    public boolean identificationActive() { return "ACTIVE".equals(settings.getStringValue("guest_identification_status")); }

    public Set<String> identificationFields() {
        return Arrays.stream(settings.getStringValueOrIfNull("guest_identification_fields", "").split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    public String verificationMethod() {
        return identificationActive() ? settings.getStringValueOrIfNull("guest_verification_method", "NONE") : "NONE";
    }

    public boolean hasPin() { return settings.getStringValue("access_pin_hash") != null; }

    /** Null when uploads are allowed right now; otherwise a guest-friendly reason. */
    public String uploadBlockedReason() {
        String status = event.getStringValue("status");
        if ("DRAFT".equals(status)) return "This event is not open for uploads yet.";
        if (!"ACTIVE".equals(status)) return "This event is no longer accepting uploads.";
        if (!Auth.isAccountUsable(owner)) return "This event is no longer accepting uploads.";
        LocalDateTime now = Utils.nowUtc();
        LocalDateTime opens = Utils.parseDateTime(settings.get("upload_opens_at"));
        LocalDateTime closes = Utils.parseDateTime(settings.get("upload_closes_at"));
        if (opens != null && now.isBefore(opens)) return "Uploads open at " + Utils.isoUtc(opens) + ".";
        if (closes != null && now.isAfter(closes)) return "Uploads for this event closed at " + Utils.isoUtc(closes) + ".";
        return null;
    }

    /** Gallery state for guests: HOST_ONLY, NOT_YET (with time) or OPEN. */
    public boolean galleryOpenFor(boolean isJoinedGuest) {
        String vis = settings.getStringValueOrIfNull("gallery_visibility", "HOST_ONLY");
        if ("HOST_ONLY".equals(vis)) return false;
        if ("GUESTS".equals(vis) && !isJoinedGuest) return false;
        LocalDateTime from = Utils.parseDateTime(settings.get("gallery_available_from"));
        return from == null || !Utils.nowUtc().isBefore(from);
    }

    public String uploadUrl() { return AppConfig.portalUrl() + "/u/" + event.getStringValue("upload_token"); }

    public String slideshowUrl() { return AppConfig.portalUrl() + "/show/" + event.getStringValue("slideshow_token"); }

    public static EventBundle bySlideshowToken(String token) {
        FlexicoreHashMap e = token == null ? null : Db.one("SELECT * FROM like_events WHERE slideshow_token = ?", token);
        if (e == null || "ARCHIVED".equals(e.getStringValue("status"))) throw ApiException.notFound("This slideshow link is no longer valid.");
        return of(e);
    }

    /** AI tagging switched on for this event and available on the server. */
    public boolean aiTaggingOn() { return Params.asBool(settings.get("ai_tagging_enabled")) && AiTaggingService.available(); }

    /** Face search switched on for this event and available on the server. */
    public boolean faceSearchOn() { return Params.asBool(settings.get("face_search_enabled")) && FaceService.available(); }
}
