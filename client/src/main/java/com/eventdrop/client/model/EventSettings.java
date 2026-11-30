package com.eventdrop.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;

/**
 * Per-event settings. When sending, only non-null fields are changed, so build just what you want to set:
 * <pre>{@code
 * EventSettings.builder().moderationMode("MANUAL").maxFilesPerGuest(30).build()
 * }</pre>
 * To remove a limit, use {@link Builder#noLimit(String...)} with the JSON field name, e.g. {@code noLimit("max_files_per_guest")}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class EventSettings {
    /** JSON field names to send as explicit null (limits to remove). */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public final java.util.Set<String> cleared = new java.util.LinkedHashSet<>();

    @JsonProperty("guest_identification_status") public String guestIdentificationStatus;   // ACTIVE | INACTIVE
    @JsonProperty("guest_identification_fields") public List<String> guestIdentificationFields; // NAME, EMAIL, PHONE
    @JsonProperty("guest_verification_method") public String guestVerificationMethod;       // NONE | EMAIL_OTP | SMS_OTP
    @JsonProperty("access_pin") public String accessPin;                                    // write-only; "" removes the PIN
    @JsonProperty("has_access_pin") public Boolean hasAccessPin;                            // read-only
    @JsonProperty("moderation_mode") public String moderationMode;                          // AUTO_APPROVE | MANUAL
    @JsonProperty("gallery_visibility") public String galleryVisibility;                    // HOST_ONLY | GUESTS | PUBLIC
    @JsonProperty("gallery_available_from") public Instant galleryAvailableFrom;
    @JsonProperty("show_uploader_names") public Boolean showUploaderNames;
    @JsonProperty("allow_guest_download") public Boolean allowGuestDownload;
    @JsonProperty("allow_guest_delete_own") public Boolean allowGuestDeleteOwn;
    @JsonProperty("allow_captions") public Boolean allowCaptions;
    @JsonProperty("allowed_media_types") public List<String> allowedMediaTypes;             // IMAGE, VIDEO
    @JsonProperty("max_file_size_bytes") public Long maxFileSizeBytes;
    @JsonProperty("max_video_duration_seconds") public Long maxVideoDurationSeconds;
    @JsonProperty("max_files_per_guest") public Long maxFilesPerGuest;
    @JsonProperty("max_bytes_per_guest") public Long maxBytesPerGuest;
    @JsonProperty("max_total_files") public Long maxTotalFiles;
    @JsonProperty("max_total_bytes") public Long maxTotalBytes;
    @JsonProperty("max_guests") public Long maxGuests;
    @JsonProperty("upload_opens_at") public Instant uploadOpensAt;
    @JsonProperty("upload_closes_at") public Instant uploadClosesAt;
    @JsonProperty("reject_duplicates") public Boolean rejectDuplicates;
    @JsonProperty("ai_tagging_enabled") public Boolean aiTaggingEnabled;
    @JsonProperty("face_search_enabled") public Boolean faceSearchEnabled;
    @JsonProperty("slideshow_interval_seconds") public Long slideshowIntervalSeconds;
    @JsonProperty("slideshow_show_qr") public Boolean slideshowShowQr;
    @JsonProperty("slideshow_include_videos") public Boolean slideshowIncludeVideos;
    @JsonProperty("storage_connection_id") public Long storageConnectionId;

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private final EventSettings s = new EventSettings();

        /** Anyone with the QR code can upload, no details asked. */
        public Builder anonymousGuests() { s.guestIdentificationStatus = "INACTIVE"; return this; }

        /** Ask guests for these details (NAME, EMAIL, PHONE), optionally verified with NONE, EMAIL_OTP or SMS_OTP. */
        public Builder identifyGuests(String verificationMethod, String... fields) {
            s.guestIdentificationStatus = "ACTIVE";
            s.guestIdentificationFields = List.of(fields);
            s.guestVerificationMethod = verificationMethod;
            return this;
        }

        public Builder accessPin(String pin) { s.accessPin = pin; return this; }
        public Builder moderationMode(String v) { s.moderationMode = v; return this; }
        public Builder galleryVisibility(String v) { s.galleryVisibility = v; return this; }
        public Builder galleryAvailableFrom(Instant v) { s.galleryAvailableFrom = v; return this; }
        public Builder showUploaderNames(boolean v) { s.showUploaderNames = v; return this; }
        public Builder allowGuestDownload(boolean v) { s.allowGuestDownload = v; return this; }
        public Builder allowGuestDeleteOwn(boolean v) { s.allowGuestDeleteOwn = v; return this; }
        public Builder allowCaptions(boolean v) { s.allowCaptions = v; return this; }
        public Builder allowedMediaTypes(String... types) { s.allowedMediaTypes = List.of(types); return this; }
        public Builder maxFileSizeBytes(long v) { s.maxFileSizeBytes = v; return this; }
        public Builder maxVideoDurationSeconds(long v) { s.maxVideoDurationSeconds = v; return this; }
        public Builder maxFilesPerGuest(long v) { s.maxFilesPerGuest = v; return this; }
        public Builder maxBytesPerGuest(long v) { s.maxBytesPerGuest = v; return this; }
        public Builder maxTotalFiles(long v) { s.maxTotalFiles = v; return this; }
        public Builder maxTotalBytes(long v) { s.maxTotalBytes = v; return this; }
        public Builder maxGuests(long v) { s.maxGuests = v; return this; }
        public Builder uploadWindow(Instant opens, Instant closes) { s.uploadOpensAt = opens; s.uploadClosesAt = closes; return this; }
        public Builder rejectDuplicates(boolean v) { s.rejectDuplicates = v; return this; }
        public Builder aiTagging(boolean v) { s.aiTaggingEnabled = v; return this; }
        public Builder faceSearch(boolean v) { s.faceSearchEnabled = v; return this; }
        public Builder slideshow(long intervalSeconds, boolean showQr, boolean includeVideos) {
            s.slideshowIntervalSeconds = intervalSeconds; s.slideshowShowQr = showQr; s.slideshowIncludeVideos = includeVideos; return this;
        }
        public Builder storageConnectionId(long v) { s.storageConnectionId = v; return this; }
        /** Store files on the server only (disconnect the cloud drive for this event). */
        public Builder localStorageOnly() { s.cleared.add("storage_connection_id"); return this; }
        /** Remove limits, by JSON field name: max_file_size_bytes, max_files_per_guest, max_total_bytes, upload_closes_at, ... */
        public Builder noLimit(String... jsonFields) { s.cleared.addAll(List.of(jsonFields)); return this; }
        public EventSettings build() { return s; }
    }
}
