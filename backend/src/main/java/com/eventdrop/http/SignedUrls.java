package com.eventdrop.http;

import com.eventdrop.config.AppConfig;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;

/**
 * Expiring HMAC-signed links so &lt;img&gt;/&lt;video&gt; tags and downloads work without auth headers.
 * Path is relative to the REST base, e.g. "/v1/files/media/med_xxx/thumb".
 */
public final class SignedUrls {
    private SignedUrls() {}

    public static String sign(String path) { return sign(path, AppConfig.signedUrlExpiry); }

    public static String sign(String path, Duration ttl) {
        long exp = System.currentTimeMillis() / 1000 + ttl.toSeconds();
        // round up to the hour so URLs stay stable (browser cache friendly) within a window
        exp = ((exp / 3600) + 1) * 3600;
        return AppConfig.restUrl() + path + "?exp=" + exp + "&sig=" + hmac(path + "|" + exp);
    }

    public static void verify(String path, String exp, String sig) {
        if (exp == null || sig == null) throw ApiException.forbidden("Missing signature");
        long e;
        try { e = Long.parseLong(exp); } catch (NumberFormatException x) { throw ApiException.forbidden("Bad signature"); }
        if (e < System.currentTimeMillis() / 1000) throw ApiException.forbidden("Link expired - refresh the page");
        String expected = hmac(path + "|" + exp);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), sig.getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.forbidden("Bad signature");
        }
    }

    private static String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(("signed-url:" + AppConfig.jwtSecret).getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
