package com.eventdrop.client;

import com.eventdrop.client.model.*;
import com.eventdrop.client.webhook.WebhookEvent;
import com.eventdrop.client.webhook.WebhookVerifier;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs against a real EventDrop server. Skipped unless these are set:
 *   EVENTDROP_IT_URL            e.g. http://localhost:9010
 *   EVENTDROP_IT_API_KEY        a platform API key
 *   EVENTDROP_IT_WEBHOOK_SECRET that platform's webhook signing secret, with its webhook URL pointed at
 *                               http://127.0.0.1:EVENTDROP_IT_HOOK_PORT/hook  (EVENTDROP_IT_HOOK_PORT, default 18765)
 */
class LiveServerTest {

    @Test
    void fullPlatformFlow() throws Exception {
        String url = System.getenv("EVENTDROP_IT_URL"), key = System.getenv("EVENTDROP_IT_API_KEY");
        assumeTrue(url != null && key != null, "EVENTDROP_IT_URL / EVENTDROP_IT_API_KEY not set");
        String secret = System.getenv("EVENTDROP_IT_WEBHOOK_SECRET");
        int hookPort = Integer.parseInt(System.getenv().getOrDefault("EVENTDROP_IT_HOOK_PORT", "18765"));

        // receive webhooks and verify them with the client's verifier
        BlockingQueue<WebhookEvent> hooks = new ArrayBlockingQueue<>(100);
        HttpServer hookServer = null;
        if (secret != null) {
            WebhookVerifier verifier = new WebhookVerifier(secret);
            hookServer = HttpServer.create(new InetSocketAddress("127.0.0.1", hookPort), 0);
            hookServer.createContext("/hook", ex -> {
                byte[] body = ex.getRequestBody().readAllBytes();
                int status = 200;
                try {
                    hooks.add(verifier.verify(ex.getRequestHeaders().getFirst(WebhookVerifier.SIGNATURE_HEADER), body));
                } catch (WebhookVerifier.WebhookVerificationException e) {
                    status = 400;
                }
                ex.sendResponseHeaders(status, -1);
                ex.close();
            });
            hookServer.start();
        }

        try {
            EventDropClient ed = EventDropClient.builder().baseUrl(url).apiKey(key).build();
            assertFalse(ed.whoAmI().path("name").asText().isEmpty());

            String ref = "it-" + System.currentTimeMillis();
            Host host = ed.hosts().create(HostRequest.builder().fullName("Client IT Host").email(ref + "@example.com")
                    .externalRef(ref).planCode("PRO").validUntil(Instant.now().plus(30, ChronoUnit.DAYS)).build());
            assertTrue(host.isUsable());
            assertEquals(host.id(), ed.hosts().findByExternalRef(ref).orElseThrow().id());

            Event event = ed.events().create(EventRequest.builder().hostId(host.id()).externalRef(ref + "-evt").title("Client IT Gala")
                    .startsAt(Instant.parse("2026-12-12T16:00:00Z"))
                    .settings(EventSettings.builder().identifyGuests("NONE", "NAME").moderationMode("MANUAL")
                            .maxFilesPerGuest(30).galleryVisibility("GUESTS").slideshow(6, true, false).build())
                    .build());
            assertNotNull(event.guestUrl());
            assertTrue(event.links().slideshowUrl().contains("/show/"));
            assertEquals(30L, event.settings().maxFilesPerGuest);
            assertEquals(Instant.parse("2026-12-12T16:00:00Z"), event.startsAt());

            Event updated = ed.events().updateSettings(event.id(), EventSettings.builder().noLimit("max_files_per_guest").build());
            assertNull(updated.settings().maxFilesPerGuest, "noLimit removed the limit");

            assertEquals(event.id(), ed.events().findByExternalRef(ref + "-evt").orElseThrow().id());
            byte[] png = ed.events().qrPng(event.id(), 400);
            assertEquals((byte) 0x89, png[0]);
            assertTrue(ed.events().qrSvg(event.id()).startsWith("<svg"));
            byte[] pdf = ed.events().posterPdf(event.id(), "cards");
            assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));

            assertEquals(0, ed.media().list(event.id(), MediaQuery.all().moderationStatus("PENDING")).total());
            assertTrue(ed.media().zipDownloadUrl(event.id(), "ALL").contains("/files/zip/"));

            SsoLink sso = ed.hosts().ssoLink(host.id(), Duration.ofMinutes(5), "/events/" + event.id());
            assertTrue(sso.loginUrl().contains("/portal/sso#token="));

            Event closed = ed.events().close(event.id());
            assertEquals("CLOSED", closed.status());
            assertFalse(closed.acceptingUploads());

            Host expired = ed.hosts().setAccessUntil(host.id(), Instant.now().minusSeconds(60));
            assertEquals("EXPIRED", expired.accountState());

            EventDropException e = assertThrows(EventDropException.class, () -> ed.events().get(999_999_999L));
            assertTrue(e.isNotFound());

            if (secret != null) {
                WebhookEvent first = hooks.poll(30, TimeUnit.SECONDS);
                assertNotNull(first, "a signed webhook arrived and verified");
                assertTrue(first.type().startsWith("event."));
                assertEquals(event.id(), first.eventId());
            }
            ed.events().delete(event.id());
        } finally {
            if (hookServer != null) hookServer.stop(0);
        }
    }
}
