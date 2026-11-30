package com.eventdrop.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Guest(
        long id,
        @JsonProperty("guest_uid") String guestUid,
        @JsonProperty("display_name") String displayName,
        String email,
        @JsonProperty("phone_no") Long phoneNo,
        @JsonProperty("is_verified") boolean verified,
        String status,
        @JsonProperty("media_count") long mediaCount,
        @JsonProperty("total_bytes") long totalBytes,
        @JsonProperty("last_seen_at") Instant lastSeenAt) {}
