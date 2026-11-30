package com.eventdrop.client;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Filters for listing an event's uploads. Use {@link #since(Instant)} to poll for new ones. */
public final class MediaQuery {
    final Map<String, String> params = new LinkedHashMap<>();

    public static MediaQuery all() { return new MediaQuery(); }

    /** PENDING, APPROVED or REJECTED. */
    public MediaQuery moderationStatus(String v) { params.put("moderation_status", v); return this; }
    /** IMAGE or VIDEO. */
    public MediaQuery mediaType(String v) { params.put("media_type", v); return this; }
    /** Only uploads after this moment (exclusive). */
    public MediaQuery since(Instant v) { params.put("since", v.toString()); return this; }
    public MediaQuery guestUid(String v) { params.put("guest_uid", v); return this; }
    /** Uploads with this AI tag (when AI tagging is on). */
    public MediaQuery tag(String v) { params.put("tag", v); return this; }
    /** Free text over tags, AI descriptions and captions. */
    public MediaQuery search(String v) { params.put("q", v); return this; }
    public MediaQuery oldestFirst() { params.put("sort", "oldest"); return this; }
    public MediaQuery page(int page, int size) { params.put("page", String.valueOf(page)); params.put("size", String.valueOf(size)); return this; }
}
