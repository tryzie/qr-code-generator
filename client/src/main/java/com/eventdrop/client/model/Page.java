package com.eventdrop.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Page<T>(List<T> items, long total, int page, int size) {
    public boolean hasMore() { return (long) page * size < total; }
}
