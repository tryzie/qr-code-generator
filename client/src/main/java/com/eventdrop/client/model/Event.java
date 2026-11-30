package com.eventdrop.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * An event. {@link Links#uploadUrl()} is what the QR code encodes; {@link Links#embedHtml()} is an iframe snippet.
 * Fields only returned by the detail endpoint ({@code settings}, {@code stats}, {@code links}) are null in list results.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Event(
        long id,
        @JsonProperty("user_id") long hostId,
        @JsonProperty("external_ref") String externalRef,
        @JsonProperty("event_code") String eventCode,
        @JsonProperty("upload_token") String uploadToken,
        String title,
        String description,
        String venue,
        @JsonProperty("starts_at") Instant startsAt,
        @JsonProperty("ends_at") Instant endsAt,
        @JsonProperty("theme_color") String themeColor,
        String status,
        @JsonProperty("upload_url") String uploadUrl,
        @JsonProperty("accepting_uploads") Boolean acceptingUploads,
        @JsonProperty("not_accepting_reason") String notAcceptingReason,
        EventSettings settings,
        EventStats stats,
        Links links,
        @JsonProperty("media_count") Long mediaCount,
        @JsonProperty("pending_count") Long pendingCount,
        @JsonProperty("guest_count") Long guestCount,
        @JsonProperty("date_created") Instant dateCreated) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Links(
            @JsonProperty("upload_url") String uploadUrl,
            @JsonProperty("embed_url") String embedUrl,
            @JsonProperty("embed_html") String embedHtml,
            @JsonProperty("slideshow_url") String slideshowUrl) {}

    /** The guest upload page (the QR target), whichever form of the event this is. */
    public String guestUrl() { return links != null ? links.uploadUrl() : uploadUrl; }
}
