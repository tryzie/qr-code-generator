package com.eventdrop.storage;

import com.eventdrop.constants.AppConstants.StorageProvider;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import java.io.IOException;
import java.io.InputStream;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

/** Base for OAuth2 cloud drives: token exchange/refresh and HTTP helpers. */
public abstract class CloudProvider {
    /** 10 MiB: a multiple of Google's 256 KiB and OneDrive's 320 KiB chunk granularity. */
    protected static final int UPLOAD_CHUNK = 10 * 1024 * 1024;

    protected static final HttpClient HTTP = HttpClient.newBuilder()
            .proxy(ProxySelector.getDefault())
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public abstract StorageProvider code();
    public abstract String displayName();
    public abstract boolean enabled();
    protected abstract String clientId();
    protected abstract String clientSecret();
    protected abstract String tokenUrl();
    protected abstract String scope();

    public abstract String authorizeUrl(String state);

    /** Label of the connected account (email) shown in the dashboard. */
    protected abstract String fetchAccountLabel(String accessToken) throws Exception;

    /** Uploads a local file into {root}/{folder}/ and returns the provider's file reference. */
    public abstract String upload(CloudCredentials cred, String folder, String fileName, String mime, Path file) throws Exception;

    public abstract RemoteStream download(CloudCredentials cred, String ref, String rangeHeader) throws Exception;

    public abstract void delete(CloudCredentials cred, String ref) throws Exception;

    public String redirectUri() {
        return com.eventdrop.config.AppConfig.restUrl() + "/v1/storage/oauth/" + code().name() + "/callback";
    }

    /** Exchanges an authorization code. Returns {credentials: {...}, account_label}. */
    public FlexicoreHashMap exchangeCode(String code) throws Exception {
        FlexicoreHashMap tok = postForm(tokenUrl(), Map.of(
                "grant_type", "authorization_code",
                "code", code,
                "client_id", clientId(),
                "client_secret", clientSecret(),
                "redirect_uri", redirectUri()));
        if (tok.getStringValue("refresh_token") == null) {
            throw new IllegalStateException("Provider did not return a refresh token. Remove the app from your account's connected apps and try again.");
        }
        FlexicoreHashMap creds = new FlexicoreHashMap()
                .putValue("refresh_token", tok.getStringValue("refresh_token"))
                .putValue("access_token", tok.getStringValue("access_token"))
                .putValue("access_expires_at", System.currentTimeMillis() + expiresInMs(tok));
        return new FlexicoreHashMap()
                .putValue("credentials", creds)
                .putValue("account_label", fetchAccountLabel(tok.getStringValue("access_token")));
    }

    /** Valid access token, refreshing (and persisting) if it expires within a minute. */
    public String accessToken(CloudCredentials cred) throws Exception {
        synchronized (cred.lock()) {
            FlexicoreHashMap d = cred.data();
            Object expObj = d.get("access_expires_at");
            long exp = expObj == null ? 0 : ((Number) expObj).longValue();
            if (d.getStringValue("access_token") != null && exp - 60_000 > System.currentTimeMillis()) {
                return d.getStringValue("access_token");
            }
            Map<String, String> form = new java.util.HashMap<>(Map.of(
                    "grant_type", "refresh_token",
                    "refresh_token", d.getStringValue("refresh_token"),
                    "client_id", clientId(),
                    "client_secret", clientSecret()));
            if (scope() != null) form.put("scope", scope());
            FlexicoreHashMap tok = postForm(tokenUrl(), form);
            d.put("access_token", tok.getStringValue("access_token"));
            d.put("access_expires_at", System.currentTimeMillis() + expiresInMs(tok));
            if (tok.getStringValue("refresh_token") != null) d.put("refresh_token", tok.getStringValue("refresh_token"));
            cred.save();
            return d.getStringValue("access_token");
        }
    }

    private static long expiresInMs(FlexicoreHashMap tok) {
        Object e = tok.get("expires_in");
        long s = e == null ? 3600 : Long.parseLong(e.toString());
        return s * 1000;
    }

    // ------------------------------------------------------------------ HTTP helpers
    protected static FlexicoreHashMap postForm(String url, Map<String, String> form) throws Exception {
        String body = form.entrySet().stream()
                .map(e -> enc(e.getKey()) + "=" + enc(e.getValue()))
                .collect(Collectors.joining("&"));
        HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() >= 300) throw new IOException("Token endpoint " + r.statusCode() + ": " + r.body());
        return Utils.toHashMap(r.body());
    }

    protected static HttpResponse<String> send(HttpRequest req) throws Exception {
        return HTTP.send(req, HttpResponse.BodyHandlers.ofString());
    }

    protected static HttpResponse<InputStream> sendStream(HttpRequest req) throws Exception {
        return HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
    }

    protected static FlexicoreHashMap expectJson(HttpResponse<String> r, String what) throws IOException {
        if (r.statusCode() >= 300) throw new IOException(what + " failed (" + r.statusCode() + "): " + truncate(r.body()));
        return Utils.toHashMap(r.body());
    }

    protected static RemoteStream toRemote(HttpResponse<InputStream> r) throws IOException {
        if (r.statusCode() >= 300) {
            String err = new String(r.body().readNBytes(2000), StandardCharsets.UTF_8);
            r.body().close();
            throw new IOException("Download failed (" + r.statusCode() + "): " + err);
        }
        long len = r.headers().firstValueAsLong("Content-Length").orElse(-1);
        return new RemoteStream(r.statusCode(), len, r.headers().firstValue("Content-Range").orElse(null), r.body());
    }

    protected static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    protected static String encPath(String s) { return enc(s).replace("+", "%20"); }

    protected static String truncate(String s) { return s == null ? "" : s.length() > 500 ? s.substring(0, 500) : s; }

    protected static byte[] readChunk(java.nio.channels.FileChannel ch, long offset, int len) throws IOException {
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(len);
        while (buf.hasRemaining()) {
            int n = ch.read(buf, offset + buf.position());
            if (n < 0) break;
        }
        return buf.array();
    }
}
