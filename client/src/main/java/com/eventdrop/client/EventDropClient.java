package com.eventdrop.client;

import com.eventdrop.client.model.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Client for the EventDrop REST API (v1), authenticated with a platform API key.
 * Thread-safe; create one and reuse it.
 *
 * <pre>{@code
 * EventDropClient eventDrop = EventDropClient.builder()
 *     .baseUrl("https://photos.example.com")
 *     .apiKey(System.getenv("EVENTDROP_API_KEY"))
 *     .build();
 *
 * Host host = eventDrop.hosts().create(HostRequest.builder()
 *     .fullName("Amina Otieno").email("amina@example.com").externalRef("org-42")
 *     .planCode("PRO").validUntil(Instant.parse("2027-01-31T23:59:00Z")).build());
 *
 * Event event = eventDrop.events().create(EventRequest.builder()
 *     .hostId(host.id()).externalRef("evt-9001").title("Nairobi Tech Gala")
 *     .settings(EventSettings.builder().moderationMode("MANUAL").build())
 *     .build());
 *
 * byte[] qrPng = eventDrop.events().qrPng(event.id(), 800);
 * }</pre>
 */
public final class EventDropClient {
    private static final String REST_PATH = "/api/rest/v1";

    private final String apiBase;
    private final String apiKey;
    private final Duration timeout;
    private final int maxRetries;
    private final HttpClient http;
    final ObjectMapper mapper;

    private final Hosts hosts = new Hosts();
    private final Events events = new Events();
    private final MediaApi media = new MediaApi();
    private final Guests guests = new Guests();

    private EventDropClient(Builder b) {
        String base = Objects.requireNonNull(b.baseUrl, "baseUrl is required").replaceAll("/+$", "");
        this.apiBase = base.endsWith(REST_PATH) ? base : base + REST_PATH;
        this.apiKey = Objects.requireNonNull(b.apiKey, "apiKey is required");
        this.timeout = b.timeout;
        this.maxRetries = b.maxRetries;
        this.http = b.httpClient != null ? b.httpClient
                : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
        this.mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
    }

    public static Builder builder() { return new Builder(); }

    public Hosts hosts() { return hosts; }
    public Events events() { return events; }
    public MediaApi media() { return media; }
    public Guests guests() { return guests; }

    /** Details of the platform this API key belongs to; a cheap way to check the key works. */
    public JsonNode whoAmI() { return request("GET", "/tenant/me", null, JsonNode.class); }

    // =================================================================== hosts
    public final class Hosts {
        public Host create(HostRequest r) { return request("POST", "/users", r, Host.class); }

        public Host get(long id) { return request("GET", "/users/" + id, null, Host.class); }

        public Host update(long id, HostRequest r) { return request("PUT", "/users/" + id, r, Host.class); }

        /** Searches name, email and external reference. Page numbers start at 1. */
        public Page<Host> list(String query, int page) {
            return requestPage("/users" + qs(Map.of("q", nz(query), "page", String.valueOf(page), "size", "50")), Host.class);
        }

        public Optional<Host> findByExternalRef(String externalRef) {
            return list(externalRef, 1).items().stream().filter(h -> externalRef.equals(h.externalRef())).findFirst();
        }

        /** Moves the end of the host's access window (null removes the end date). */
        public Host setAccessUntil(long id, Instant until) {
            ObjectNode body = mapper.createObjectNode();
            if (until == null) body.putNull("account_valid_until");
            else body.put("account_valid_until", until.toString());
            return request("PUT", "/users/" + id, body, Host.class);
        }

        public Host suspend(long id) { return update(id, HostRequest.builder().status("SUSPENDED").build()); }

        public Host reactivate(long id) { return update(id, HostRequest.builder().status("ACTIVE").build()); }

        /**
         * A link that signs the host into their EventDrop dashboard without a password.
         * @param redirectPath page to open after sign-in, e.g. "/events/12/media" (null for the events list)
         */
        public SsoLink ssoLink(long id, Duration validFor, String redirectPath) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ttl_minutes", Math.max(1, validFor.toMinutes()));
            if (redirectPath != null) body.put("redirect_path", redirectPath);
            return request("POST", "/users/" + id + "/sso", body, SsoLink.class);
        }
    }

    // =================================================================== events
    public final class Events {
        public Event create(EventRequest r) { return request("POST", "/events", withSettings(r, r.settings), Event.class); }

        public Event get(long id) { return request("GET", "/events/" + id, null, Event.class); }

        /** Changes the fields set on the request, including nested settings. */
        public Event update(long id, EventRequest r) { return request("PUT", "/events/" + id, withSettings(r, r.settings), Event.class); }

        public Event updateSettings(long id, EventSettings settings) {
            return request("PUT", "/events/" + id + "/settings", settingsNode(settings), Event.class);
        }

        /** @param status null for current events, or DRAFT, ACTIVE, CLOSED, ARCHIVED */
        public Page<Event> list(String status, Long hostId, int page) {
            Map<String, String> p = new LinkedHashMap<>();
            p.put("status", nz(status));
            p.put("user_id", hostId == null ? "" : hostId.toString());
            p.put("page", String.valueOf(page));
            p.put("size", "50");
            return requestPage("/events" + qs(p), Event.class);
        }

        public Optional<Event> findByExternalRef(String externalRef) {
            Page<Event> p = requestPage("/events" + qs(Map.of("external_ref", externalRef)), Event.class);
            return p.items().stream().findFirst().map(e -> get(e.id()));
        }

        public Event open(long id) { return setStatus(id, "ACTIVE"); }
        public Event close(long id) { return setStatus(id, "CLOSED"); }
        public Event archive(long id) { return setStatus(id, "ARCHIVED"); }

        public Event setStatus(long id, String status) {
            return request("POST", "/events/" + id + "/status", Map.of("status", status), Event.class);
        }

        /** Issues a new QR code / upload link. Printed codes and shared links stop working. */
        public Event replaceQrCode(long id) { return request("POST", "/events/" + id + "/rotate-token", Map.of(), Event.class); }

        /** Issues a new slideshow link. Screens showing the old one stop updating. */
        public Event replaceSlideshowLink(long id) { return request("POST", "/events/" + id + "/rotate-slideshow-token", Map.of(), Event.class); }

        /** Permanently deletes the event, its guests and files on the server (cloud-drive copies are kept). */
        public void delete(long id) { request("DELETE", "/events/" + id, null, JsonNode.class); }

        public EventStats stats(long id) { return request("GET", "/events/" + id + "/stats", null, EventStats.class); }

        public byte[] qrPng(long id, int sizePx) { return bytes("/events/" + id + "/qr?format=png&size=" + sizePx); }

        public String qrSvg(long id) { return new String(bytes("/events/" + id + "/qr?format=svg"), StandardCharsets.UTF_8); }

        /** @param layout "a4" (one poster) or "cards" (four table cards per A4 page) */
        public byte[] posterPdf(long id, String layout) { return bytes("/events/" + id + "/poster?layout=" + enc(layout)); }
    }

    // =================================================================== media
    public final class MediaApi {
        public Page<Media> list(long eventId, MediaQuery q) {
            return requestPage("/events/" + eventId + "/media" + qs(q == null ? Map.of() : q.params), Media.class);
        }

        /** Every upload matching the query, following pages. */
        public List<Media> listAll(long eventId, MediaQuery q) {
            List<Media> out = new ArrayList<>();
            MediaQuery query = q == null ? MediaQuery.all() : q;
            for (int page = 1; ; page++) {
                Page<Media> p = list(eventId, query.page(page, 100));
                out.addAll(p.items());
                if (!p.hasMore() || p.items().isEmpty()) return out;
            }
        }

        public int approve(long eventId, String... mediaUids) { return moderate(eventId, "APPROVE", mediaUids); }
        public int reject(long eventId, String... mediaUids) { return moderate(eventId, "REJECT", mediaUids); }

        public int approveAllPending(long eventId) {
            return request("POST", "/events/" + eventId + "/media/moderate",
                    Map.of("action", "APPROVE", "media_uids", List.of(), "all_pending", true), JsonNode.class).path("updated").asInt();
        }

        public int delete(long eventId, String... mediaUids) {
            return request("POST", "/events/" + eventId + "/media/delete", Map.of("media_uids", List.of(mediaUids)), JsonNode.class)
                    .path("deleted").asInt();
        }

        /**
         * A one-hour download link for a ZIP of the originals plus a manifest.csv.
         * @param moderationStatus ALL, APPROVED, PENDING or REJECTED
         */
        public String zipDownloadUrl(long eventId, String moderationStatus) {
            return request("POST", "/events/" + eventId + "/media/download-link", Map.of("moderation_status", moderationStatus), JsonNode.class)
                    .path("url").asText();
        }

        /** Tag counts for an event (needs AI tagging). */
        public Map<String, Long> tags(long eventId) {
            JsonNode arr = request("GET", "/events/" + eventId + "/tags", null, JsonNode.class);
            Map<String, Long> out = new LinkedHashMap<>();
            arr.forEach(n -> out.put(n.path("tag").asText(), n.path("count").asLong()));
            return out;
        }

        private int moderate(long eventId, String action, String... uids) {
            return request("POST", "/events/" + eventId + "/media/moderate", Map.of("action", action, "media_uids", List.of(uids)), JsonNode.class)
                    .path("updated").asInt();
        }
    }

    // =================================================================== guests
    public final class Guests {
        public Page<Guest> list(long eventId, String query, int page) {
            return requestPage("/events/" + eventId + "/guests" + qs(Map.of("q", nz(query), "page", String.valueOf(page))), Guest.class);
        }

        public void block(long eventId, long guestId) {
            request("POST", "/events/" + eventId + "/guests/" + guestId + "/block", Map.of("blocked", true), JsonNode.class);
        }

        public void unblock(long eventId, long guestId) {
            request("POST", "/events/" + eventId + "/guests/" + guestId + "/block", Map.of("blocked", false), JsonNode.class);
        }
    }

    // =================================================================== transport
    private Object withSettings(Object request, EventSettings settings) {
        ObjectNode node = mapper.valueToTree(request);
        if (settings != null) node.set("settings", settingsNode(settings));
        return node;
    }

    private ObjectNode settingsNode(EventSettings s) {
        ObjectNode node = mapper.valueToTree(s);
        for (String f : s.cleared) node.putNull(f);
        return node;
    }

    private <T> Page<T> requestPage(String path, Class<T> itemType) {
        JavaType type = mapper.getTypeFactory().constructParametricType(Page.class, itemType);
        JsonNode data = send("GET", path, null);
        return mapper.convertValue(data, type);
    }

    private <T> T request(String method, String path, Object body, Class<T> type) {
        JsonNode data = send(method, path, body);
        return type == JsonNode.class ? type.cast(data) : mapper.convertValue(data, type);
    }

    private JsonNode send(String method, String path, Object body) {
        HttpResponse<byte[]> res = exchange(method, path, body);
        JsonNode json;
        try {
            json = res.body().length == 0 ? mapper.createObjectNode() : mapper.readTree(res.body());
        } catch (IOException e) {
            throw new EventDropException(res.statusCode(), "BAD_RESPONSE", "Unexpected response from EventDrop (HTTP " + res.statusCode() + ")");
        }
        if (res.statusCode() >= 400 || !json.path("success").asBoolean(true)) {
            throw new EventDropException(res.statusCode(), json.path("code").asText(null),
                    json.path("error").asText("Request failed (HTTP " + res.statusCode() + ")"));
        }
        return json.path("data");
    }

    private byte[] bytes(String path) {
        HttpResponse<byte[]> res = exchange("GET", path, null);
        if (res.statusCode() >= 400) {
            String msg = "Request failed (HTTP " + res.statusCode() + ")";
            try { msg = mapper.readTree(res.body()).path("error").asText(msg); } catch (IOException ignored) { }
            throw new EventDropException(res.statusCode(), null, msg);
        }
        return res.body();
    }

    private HttpResponse<byte[]> exchange(String method, String path, Object body) {
        byte[] payload;
        try {
            payload = body == null ? null : mapper.writeValueAsBytes(body);
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not serialise request", e);
        }
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(apiBase + path))
                .timeout(timeout)
                .header("X-API-Key", apiKey)
                .header("Accept", "application/json")
                .header("User-Agent", "eventdrop-java-client/1.0");
        if (payload != null) rb.header("Content-Type", "application/json");
        rb.method(method, payload == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(payload));
        HttpRequest req = rb.build();

        // Only idempotent calls are retried automatically.
        int attempts = "GET".equals(method) || "PUT".equals(method) ? maxRetries + 1 : 1;
        for (int attempt = 1; ; attempt++) {
            try {
                HttpResponse<byte[]> res = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
                boolean retryable = res.statusCode() == 429 || res.statusCode() >= 500;
                if (!retryable || attempt >= attempts) return res;
            } catch (IOException e) {
                if (attempt >= attempts) throw new EventDropException("Could not reach EventDrop at " + apiBase + ": " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new EventDropException("Interrupted", e);
            }
            try { Thread.sleep(400L * (1L << (attempt - 1))); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new EventDropException("Interrupted", e); }
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    private static String qs(Map<String, String> params) {
        String q = params.entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
                .map(e -> enc(e.getKey()) + "=" + enc(e.getValue()))
                .collect(Collectors.joining("&"));
        return q.isEmpty() ? "" : "?" + q;
    }

    // =================================================================== builder
    public static final class Builder {
        private String baseUrl;
        private String apiKey;
        private Duration timeout = Duration.ofSeconds(30);
        private int maxRetries = 2;
        private HttpClient httpClient;

        /** The EventDrop server, e.g. https://photos.example.com (the /api/rest/v1 suffix is optional). */
        public Builder baseUrl(String v) { this.baseUrl = v; return this; }
        /** A platform API key (edk_...), created in the admin console under Integrations. */
        public Builder apiKey(String v) { this.apiKey = v; return this; }
        public Builder timeout(Duration v) { this.timeout = v; return this; }
        /** Retries for GET/PUT on connection errors, 429 and 5xx. Default 2. */
        public Builder maxRetries(int v) { this.maxRetries = Math.max(0, v); return this; }
        /** Bring your own HttpClient (proxy, TLS settings...). */
        public Builder httpClient(HttpClient v) { this.httpClient = v; return this; }
        public EventDropClient build() { return new EventDropClient(this); }
    }
}
