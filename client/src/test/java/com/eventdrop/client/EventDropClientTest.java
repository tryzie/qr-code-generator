package com.eventdrop.client;

import com.eventdrop.client.model.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the client against a stub HTTP server to check paths, headers, JSON shapes and error mapping. */
class EventDropClientTest {
    record Call(String method, String uri, String apiKey, String body) {}

    HttpServer server;
    final List<Call> calls = new ArrayList<>();
    volatile int status = 200;
    volatile String response = "{\"success\":true,\"data\":{}}";
    final AtomicInteger failFirst = new AtomicInteger();
    EventDropClient client;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(new Call(ex.getRequestMethod(), ex.getRequestURI().toString(), ex.getRequestHeaders().getFirst("X-API-Key"), body));
            int code = failFirst.getAndDecrement() > 0 ? 503 : status;
            byte[] out = (code == 503 ? "{\"success\":false,\"error\":\"busy\"}" : response).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(code, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        client = EventDropClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/")
                .apiKey("edk_test1234_secret").maxRetries(2).timeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void createsHostWithApiKeyAndParsesDates() throws Exception {
        response = "{\"success\":true,\"data\":{\"id\":7,\"full_name\":\"Amina\",\"email\":\"a@x.io\",\"external_ref\":\"org-42\","
                + "\"account_valid_until\":\"2027-01-31T23:59:00Z\",\"account_state\":\"ACTIVE\",\"unknown_field\":1}}";
        Host h = client.hosts().create(HostRequest.builder().fullName("Amina").email("a@x.io").externalRef("org-42")
                .planCode("PRO").validUntil(Instant.parse("2027-01-31T23:59:00Z")).build());
        assertEquals(7, h.id());
        assertEquals(Instant.parse("2027-01-31T23:59:00Z"), h.accountValidUntil());
        assertTrue(h.isUsable());
        Call c = calls.get(0);
        assertEquals("POST", c.method());
        assertEquals("/api/rest/v1/users", c.uri());
        assertEquals("edk_test1234_secret", c.apiKey());
        JsonNode sent = new ObjectMapper().readTree(c.body());
        assertEquals("2027-01-31T23:59:00Z", sent.path("account_valid_until").asText());
        assertEquals("PRO", sent.path("plan_code").asText());
        assertFalse(sent.has("password"), "unset fields are not sent");
    }

    @Test
    void sendsNestedSettingsAndExplicitNulls() throws Exception {
        response = "{\"success\":true,\"data\":{\"id\":3,\"user_id\":7,\"title\":\"Gala\",\"links\":{\"upload_url\":\"https://x/portal/u/abc\"}}}";
        Event e = client.events().create(EventRequest.builder().hostExternalRef("org-42").title("Gala")
                .settings(EventSettings.builder().identifyGuests("SMS_OTP", "NAME", "PHONE").maxFilesPerGuest(30)
                        .noLimit("max_total_bytes").build()).build());
        assertEquals("https://x/portal/u/abc", e.guestUrl());
        JsonNode sent = new ObjectMapper().readTree(calls.get(0).body());
        assertEquals("org-42", sent.path("host_external_ref").asText());
        JsonNode s = sent.path("settings");
        assertEquals("ACTIVE", s.path("guest_identification_status").asText());
        assertEquals("PHONE", s.path("guest_identification_fields").get(1).asText());
        assertEquals(30, s.path("max_files_per_guest").asInt());
        assertTrue(s.has("max_total_bytes") && s.get("max_total_bytes").isNull(), "noLimit sends explicit null");
        assertFalse(s.has("moderation_mode"));
    }

    @Test
    void mapsApiErrors() {
        status = 422;
        response = "{\"success\":false,\"error\":\"Plan limit reached\",\"code\":\"LIMIT_REACHED\"}";
        EventDropException ex = assertThrows(EventDropException.class, () -> client.events().get(1));
        assertEquals(422, ex.status());
        assertEquals("LIMIT_REACHED", ex.code());
        assertEquals("Plan limit reached", ex.getMessage());
        assertTrue(ex.isLimitReached());
    }

    @Test
    void retriesIdempotentCallsOnly() {
        response = "{\"success\":true,\"data\":{\"items\":[],\"total\":0,\"page\":1,\"size\":50}}";
        failFirst.set(2);
        assertEquals(0, client.events().list(null, null, 1).total());
        assertEquals(3, calls.size(), "GET retried twice then succeeded");

        calls.clear();
        failFirst.set(1);
        EventDropException ex = assertThrows(EventDropException.class, () -> client.media().approve(5, "med_a"));
        assertEquals(503, ex.status());
        assertEquals(1, calls.size(), "POST is not retried");
    }

    @Test
    void buildsMediaQueriesAndPages() {
        response = "{\"success\":true,\"data\":{\"items\":[{\"media_uid\":\"med_1\",\"media_type\":\"VIDEO\",\"size_bytes\":10,"
                + "\"duration_seconds\":4.04,\"tags\":[\"dance\"],\"date_created\":\"2026-12-12T18:04:11Z\"}],\"total\":1,\"page\":1,\"size\":40}}";
        Page<Media> p = client.media().list(9, MediaQuery.all().moderationStatus("APPROVED").tag("dance")
                .since(Instant.parse("2026-12-12T18:00:00Z")));
        assertEquals("/api/rest/v1/events/9/media?moderation_status=APPROVED&tag=dance&since=2026-12-12T18%3A00%3A00Z", calls.get(0).uri());
        assertTrue(p.items().get(0).isVideo());
        assertEquals(List.of("dance"), p.items().get(0).tags());
        assertFalse(p.hasMore());
    }

    @Test
    void ssoAndBinaryEndpoints() {
        response = "{\"success\":true,\"data\":{\"token\":\"t\",\"expires_in\":900,\"login_url\":\"https://x/portal/sso#token=t\"}}";
        SsoLink link = client.hosts().ssoLink(7, Duration.ofMinutes(15), "/events");
        assertEquals("https://x/portal/sso#token=t", link.loginUrl());
        assertTrue(calls.get(0).body().contains("\"ttl_minutes\":15"));

        response = "\u0089PNG";
        byte[] png = client.events().qrPng(3, 800);
        assertTrue(png.length > 0);
        assertEquals("/api/rest/v1/events/3/qr?format=png&size=800", calls.get(1).uri());
    }
}
