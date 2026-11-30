package com.eventdrop.client;

import com.eventdrop.client.model.EventSettings;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Create or update an event. When creating with an API key, identify the host with {@link Builder#hostId(long)}
 * or {@link Builder#hostExternalRef(String)}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class EventRequest {
    @JsonProperty("user_id") Long hostId;
    @JsonProperty("host_external_ref") String hostExternalRef;
    @JsonProperty("external_ref") String externalRef;
    @JsonProperty("title") String title;
    @JsonProperty("description") String description;
    @JsonProperty("venue") String venue;
    @JsonProperty("starts_at") Instant startsAt;
    @JsonProperty("ends_at") Instant endsAt;
    @JsonProperty("welcome_message") String welcomeMessage;
    @JsonProperty("theme_color") String themeColor;
    @JsonProperty("status") String status;
    @JsonProperty("settings") EventSettings settings;

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private final EventRequest r = new EventRequest();
        public Builder hostId(long v) { r.hostId = v; return this; }
        public Builder hostExternalRef(String v) { r.hostExternalRef = v; return this; }
        /** Your own id for this event; unique per platform. Lets you find it later with {@code events().findByExternalRef}. */
        public Builder externalRef(String v) { r.externalRef = v; return this; }
        public Builder title(String v) { r.title = v; return this; }
        public Builder description(String v) { r.description = v; return this; }
        public Builder venue(String v) { r.venue = v; return this; }
        public Builder startsAt(Instant v) { r.startsAt = v; return this; }
        public Builder endsAt(Instant v) { r.endsAt = v; return this; }
        public Builder welcomeMessage(String v) { r.welcomeMessage = v; return this; }
        /** Hex colour such as #0f6e68, used on the guest page, slideshow and poster. */
        public Builder themeColor(String v) { r.themeColor = v; return this; }
        /** DRAFT or ACTIVE (default ACTIVE). Creation only; use events().open/close/archive afterwards. */
        public Builder status(String v) { r.status = v; return this; }
        public Builder settings(EventSettings v) { r.settings = v; return this; }
        public EventRequest build() { return r; }
    }
}
