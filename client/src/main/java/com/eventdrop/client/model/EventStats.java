package com.eventdrop.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record EventStats(
        long media, long images, long videos, long pending, long approved, long rejected,
        @JsonProperty("total_bytes") long totalBytes,
        long guests,
        @JsonProperty("guests_with_uploads") long guestsWithUploads) {}
