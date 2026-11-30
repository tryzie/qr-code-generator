package com.eventdrop.client.webhook;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;

/**
 * Verifies the X-EventDrop-Signature header ({@code t=<unix seconds>,v1=<hex HMAC-SHA256(secret, t + "." + body)>})
 * and parses the payload. Pass the raw request body exactly as received - not re-serialised JSON.
 * <pre>{@code
 * WebhookVerifier verifier = new WebhookVerifier(System.getenv("EVENTDROP_WEBHOOK_SECRET"));
 * WebhookEvent event = verifier.verify(request.getHeader(WebhookVerifier.SIGNATURE_HEADER), rawBody);
 * }</pre>
 */
public final class WebhookVerifier {
    public static final String SIGNATURE_HEADER = "X-EventDrop-Signature";
    public static final String EVENT_HEADER = "X-EventDrop-Event";
    public static final String DELIVERY_HEADER = "X-EventDrop-Delivery";

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final byte[] secret;
    private final Duration tolerance;
    private final Clock clock;

    /** Rejects signatures older than 5 minutes (replay protection). */
    public WebhookVerifier(String secret) { this(secret, Duration.ofMinutes(5), Clock.systemUTC()); }

    public WebhookVerifier(String secret, Duration tolerance, Clock clock) {
        if (secret == null || secret.isBlank()) throw new IllegalArgumentException("Webhook secret is required");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.tolerance = tolerance;
        this.clock = clock;
    }

    public WebhookEvent verify(String signatureHeader, byte[] rawBody) {
        return verify(signatureHeader, new String(rawBody, StandardCharsets.UTF_8));
    }

    /** @throws WebhookVerificationException if the signature is missing, wrong or too old. */
    public WebhookEvent verify(String signatureHeader, String rawBody) {
        if (signatureHeader == null || signatureHeader.isBlank()) throw new WebhookVerificationException("Missing " + SIGNATURE_HEADER + " header");
        String t = null, v1 = null;
        for (String part : signatureHeader.split(",")) {
            String p = part.trim();
            if (p.startsWith("t=")) t = p.substring(2);
            else if (p.startsWith("v1=")) v1 = p.substring(3);
        }
        if (t == null || v1 == null) throw new WebhookVerificationException("Malformed signature header");
        long ts;
        try { ts = Long.parseLong(t); }
        catch (NumberFormatException e) { throw new WebhookVerificationException("Malformed signature timestamp"); }
        long age = Math.abs(clock.instant().getEpochSecond() - ts);
        if (age > tolerance.toSeconds()) throw new WebhookVerificationException("Signature timestamp outside tolerance (" + age + "s)");

        String expected = sign(t + "." + rawBody);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), v1.getBytes(StandardCharsets.US_ASCII))) {
            throw new WebhookVerificationException("Signature does not match");
        }
        try {
            return MAPPER.readValue(rawBody, WebhookEvent.class);
        } catch (Exception e) {
            throw new WebhookVerificationException("Signature valid but body is not a webhook event: " + e.getMessage());
        }
    }

    /** For tests: produce a header the way EventDrop does. */
    public String signatureFor(String rawBody, long unixSeconds) {
        return "t=" + unixSeconds + ",v1=" + sign(unixSeconds + "." + rawBody);
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static final class WebhookVerificationException extends RuntimeException {
        public WebhookVerificationException(String message) { super(message); }
    }
}
