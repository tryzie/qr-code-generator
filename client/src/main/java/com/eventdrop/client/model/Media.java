package com.eventdrop.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * An uploaded photo or video. The URLs are signed links valid for a few hours; fetch a fresh list rather than storing them.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Media(
        @JsonProperty("media_uid") String mediaUid,
        @JsonProperty("media_type") String mediaType,
        @JsonProperty("mime_type") String mimeType,
        @JsonProperty("size_bytes") long sizeBytes,
        Integer width,
        Integer height,
        @JsonProperty("duration_seconds") BigDecimal durationSeconds,
        String caption,
        @JsonProperty("moderation_status") String moderationStatus,
        @JsonProperty("original_filename") String originalFilename,
        @JsonProperty("uploader_name") String uploaderName,
        Guest guest,
        List<String> tags,
        @JsonProperty("ai_description") String aiDescription,
        @JsonProperty("sync_status") String syncStatus,
        @JsonProperty("thumb_url") String thumbUrl,
        @JsonProperty("display_url") String displayUrl,
        @JsonProperty("file_url") String fileUrl,
        @JsonProperty("download_url") String downloadUrl,
        @JsonProperty("date_created") Instant dateCreated) {

    public boolean isVideo() { return "VIDEO".equals(mediaType); }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Guest(@JsonProperty("guest_uid") String guestUid, @JsonProperty("display_name") String displayName,
                        String email, @JsonProperty("phone_no") Long phoneNo) {}
}
