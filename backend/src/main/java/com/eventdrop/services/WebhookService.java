package com.eventdrop.services;

import com.eventdrop.config.AESUtils;
import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.WebhookEvent;
import com.eventdrop.db.Db;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Outbound webhooks to tenants. Deliveries are queued in like_webhook_deliveries and sent by a background worker
 * with exponential back-off. Each request is signed:
 *   X-EventDrop-Signature: t={unix},v1={hex(HMAC_SHA256(secret, t + "." + body))}
 */
public final class WebhookService {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .proxy(ProxySelector.getDefault()).connectTimeout(Duration.ofSeconds(10)).build();

    private WebhookService() {}

    public static void enqueue(Object tenantIdObj, WebhookEvent type, Map<String, ?> data) {
        Long tenantId = tenantIdObj == null ? null : Long.valueOf(tenantIdObj.toString());
        if (tenantId == null) return;
        try {
            FlexicoreHashMap t = Db.one("SELECT webhook_url, webhook_events, status FROM like_tenants WHERE id = ?", tenantId);
            if (t == null || t.getStringValue("webhook_url") == null || !"ACTIVE".equals(t.getStringValue("status"))) return;
            String filter = t.getStringValueOrIfNull("webhook_events", "*");
            if (!filter.equals("*") && Arrays.stream(filter.split(",")).map(String::trim).noneMatch(type.code::equals)) return;

            String uid = Utils.uid("whd");
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", uid);
            payload.put("type", type.code);
            payload.put("created_at", Utils.isoUtc(Utils.nowUtc()));
            payload.put("data", data);
            Db.exec("INSERT INTO like_webhook_deliveries (delivery_uid, tenant_id, event_type, payload) VALUES (?, ?, ?, ?::jsonb)",
                    uid, tenantId, type.code, Utils.toJsonString(payload));
        } catch (Exception e) {
            System.err.println("[webhook] enqueue failed: " + e.getMessage());
        }
    }

    /** Called by the background worker. */
    public static void deliverDue() {
        FlexicoreArrayList due = Db.list("""
                SELECT d.id, d.delivery_uid, d.event_type, d.payload, d.attempts, t.webhook_url, t.webhook_secret_enc
                FROM like_webhook_deliveries d JOIN like_tenants t ON t.id = d.tenant_id
                WHERE d.status = 'PENDING' AND d.next_attempt_at <= NOW()
                ORDER BY d.id LIMIT 50""");
        for (FlexicoreHashMap d : due) deliver(d);
    }

    private static void deliver(FlexicoreHashMap d) {
        int attempts = ((Number) d.get("attempts")).intValue() + 1;
        String body = d.getStringValue("payload");
        Integer code = null;
        String err = null;
        try {
            String url = d.getStringValue("webhook_url");
            if (url == null) throw new IllegalStateException("Tenant has no webhook URL");
            String secretEnc = d.getStringValue("webhook_secret_enc");
            String secret = secretEnc == null ? "" : AESUtils.decrypt(secretEnc);
            long ts = System.currentTimeMillis() / 1000;
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(AppConfig.webhookTimeoutSeconds))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "EventDrop-Webhooks/1.0")
                    .header("X-EventDrop-Event", d.getStringValue("event_type"))
                    .header("X-EventDrop-Delivery", d.getStringValue("delivery_uid"))
                    .header("X-EventDrop-Signature", "t=" + ts + ",v1=" + sign(secret, ts + "." + body))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            code = r.statusCode();
            if (code >= 200 && code < 300) {
                Db.exec("UPDATE like_webhook_deliveries SET status = 'DELIVERED', attempts = ?, response_code = ?, last_error = NULL WHERE id = ?",
                        attempts, code, d.get("id"));
                return;
            }
            err = "HTTP " + code + ": " + (r.body().length() > 300 ? r.body().substring(0, 300) : r.body());
        } catch (Exception e) {
            err = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        boolean giveUp = attempts >= AppConfig.webhookMaxAttempts;
        long delaySec = Math.min(6 * 3600, 30L * (1L << Math.min(attempts, 12)));
        Db.exec("UPDATE like_webhook_deliveries SET status = ?, attempts = ?, response_code = ?, last_error = ?, next_attempt_at = NOW() + (? || ' seconds')::interval WHERE id = ?",
                giveUp ? "FAILED" : "PENDING", attempts, code, err, String.valueOf(delaySec), d.get("id"));
    }

    public static String sign(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Resend a failed delivery now. */
    public static void retry(long deliveryId) {
        Db.exec("UPDATE like_webhook_deliveries SET status = 'PENDING', next_attempt_at = NOW() WHERE id = ?", deliveryId);
    }
}
