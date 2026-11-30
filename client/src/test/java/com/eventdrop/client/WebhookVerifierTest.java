package com.eventdrop.client;

import com.eventdrop.client.webhook.WebhookEvent;
import com.eventdrop.client.webhook.WebhookVerifier;
import com.eventdrop.client.webhook.WebhookVerifier.WebhookVerificationException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class WebhookVerifierTest {
    static final String SECRET = "whsec_test";
    static final String BODY = "{\"id\":\"whd_1\",\"type\":\"media.uploaded\",\"created_at\":\"2026-12-12T18:04:11Z\","
            + "\"data\":{\"event_id\":12,\"external_ref\":\"evt-9001\",\"host_external_ref\":\"org-42\",\"media\":{\"media_uid\":\"med_x\"}}}";
    static final long NOW = 1_800_000_000L;
    final WebhookVerifier verifier = new WebhookVerifier(SECRET, Duration.ofMinutes(5), Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC));

    @Test
    void acceptsValidSignature() {
        WebhookEvent e = verifier.verify(verifier.signatureFor(BODY, NOW - 10), BODY);
        assertEquals("media.uploaded", e.type());
        assertEquals(12, e.eventId());
        assertEquals("evt-9001", e.eventExternalRef());
        assertEquals("org-42", e.hostExternalRef());
        assertEquals("med_x", e.data().path("media").path("media_uid").asText());
        assertEquals(Instant.parse("2026-12-12T18:04:11Z"), e.createdAt());
    }

    @Test
    void rejectsTamperedBody() {
        String header = verifier.signatureFor(BODY, NOW);
        assertThrows(WebhookVerificationException.class, () -> verifier.verify(header, BODY.replace("12", "13")));
    }

    @Test
    void rejectsWrongSecret() {
        String header = new WebhookVerifier("other").signatureFor(BODY, NOW);
        assertThrows(WebhookVerificationException.class, () -> verifier.verify(header, BODY));
    }

    @Test
    void rejectsOldTimestamp() {
        String header = verifier.signatureFor(BODY, NOW - 600);
        WebhookVerificationException e = assertThrows(WebhookVerificationException.class, () -> verifier.verify(header, BODY));
        assertTrue(e.getMessage().contains("tolerance"));
    }

    @Test
    void rejectsMissingOrMalformedHeader() {
        assertThrows(WebhookVerificationException.class, () -> verifier.verify(null, BODY));
        assertThrows(WebhookVerificationException.class, () -> verifier.verify("v1=abc", BODY));
        assertThrows(WebhookVerificationException.class, () -> verifier.verify("t=abc,v1=abc", BODY));
    }
}
