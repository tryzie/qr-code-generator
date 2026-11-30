package com.eventdrop.client.webhook;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * A verified webhook. {@link #data()} always has event_id, external_ref, event_code, title, status, host_id,
 * host_external_ref and upload_url; media.* types add "media" (or "media_uids"), guest.joined adds "guest".
 * {@link #id()} is unique per delivery - store it to ignore retries you've already processed.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WebhookEvent(String id, String type, Instant created_at, JsonNode data) {
    public static final String EVENT_CREATED = "event.created";
    public static final String EVENT_UPDATED = "event.updated";
    public static final String EVENT_STATUS_CHANGED = "event.status_changed";
    public static final String GUEST_JOINED = "guest.joined";
    public static final String MEDIA_UPLOADED = "media.uploaded";
    public static final String MEDIA_APPROVED = "media.approved";
    public static final String MEDIA_REJECTED = "media.rejected";
    public static final String MEDIA_DELETED = "media.deleted";
    public static final String MEDIA_SYNCED = "media.synced";
    public static final String MEDIA_TAGGED = "media.tagged";

    public Instant createdAt() { return created_at; }
    public long eventId() { return data.path("event_id").asLong(); }
    public String eventExternalRef() { return data.path("external_ref").isNull() ? null : data.path("external_ref").asText(null); }
    public String hostExternalRef() { return data.path("host_external_ref").isNull() ? null : data.path("host_external_ref").asText(null); }
}
