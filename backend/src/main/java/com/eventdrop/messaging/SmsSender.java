package com.eventdrop.messaging;

import com.eventdrop.config.AppConfig;
import com.eventdrop.utils.Utils;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Generic HTTP SMS gateway driven by conf.xml MESSAGING/SMS (BODY_TEMPLATE with {phone} and {message}). */
public final class SmsSender {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .proxy(ProxySelector.getDefault()).connectTimeout(Duration.ofSeconds(15)).build();

    private SmsSender() {}

    public static void send(long phone, String message) throws Exception {
        if (!"HTTP".equals(AppConfig.smsMode)) {
            System.out.println("[sms:LOG] to=" + phone + " message=" + message);
            return;
        }
        boolean json = AppConfig.smsContentType.contains("json");
        String phoneStr = String.valueOf(phone);
        String body = AppConfig.smsBodyTemplate
                .replace("{phone}", json ? Utils.jsonEscape(phoneStr) : URLEncoder.encode(phoneStr, StandardCharsets.UTF_8))
                .replace("{message}", json ? Utils.jsonEscape(message) : URLEncoder.encode(message, StandardCharsets.UTF_8));
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(AppConfig.smsUrl))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", AppConfig.smsContentType)
                .method(AppConfig.smsMethod.toUpperCase(), HttpRequest.BodyPublishers.ofString(body));
        if (!AppConfig.smsAuthHeaderName.isBlank() && !AppConfig.smsAuthHeaderValue.isBlank()) {
            b.header(AppConfig.smsAuthHeaderName, AppConfig.smsAuthHeaderValue);
        }
        HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() >= 300) throw new IOException("SMS gateway returned " + r.statusCode() + ": " + r.body());
    }
}
