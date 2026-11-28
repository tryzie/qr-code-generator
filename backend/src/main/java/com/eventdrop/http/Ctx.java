package com.eventdrop.http;

import com.eventdrop.config.AppConfig;
import com.eventdrop.utils.Utils;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/** Per-request helper around Undertow's exchange. Always used on a worker thread in blocking mode. */
public final class Ctx {
    private static final int MAX_JSON_BODY = 1024 * 1024;

    public final HttpServerExchange ex;
    private Principal principal;
    private FlexicoreHashMap body;

    public Ctx(HttpServerExchange ex) { this.ex = ex; }

    public Principal principal() {
        if (principal == null) throw ApiException.unauthorized("Authentication required");
        return principal;
    }

    public Principal principalOrNull() { return principal; }
    void setPrincipal(Principal p) { this.principal = p; }

    public String method() { return ex.getRequestMethod().toString(); }

    public String path(String name) {
        Deque<String> d = ex.getQueryParameters().get(name);
        if (d == null || d.isEmpty()) throw ApiException.badRequest("Missing path parameter " + name);
        return d.getFirst();
    }

    public long pathLong(String name) {
        try { return Long.parseLong(path(name)); }
        catch (NumberFormatException e) { throw ApiException.notFound("Not found"); }
    }

    public String query(String name) {
        Deque<String> d = ex.getQueryParameters().get(name);
        return d == null || d.isEmpty() ? null : d.getFirst();
    }

    public int queryInt(String name, int def) {
        String v = query(name);
        if (v == null || v.isBlank()) return def;
        try { return Integer.parseInt(v.trim()); }
        catch (NumberFormatException e) { throw ApiException.badRequest(name + " must be a number"); }
    }

    public Long queryLong(String name) {
        String v = query(name);
        if (v == null || v.isBlank()) return null;
        try { return Long.parseLong(v.trim()); }
        catch (NumberFormatException e) { throw ApiException.badRequest(name + " must be a number"); }
    }

    public String header(String name) { return ex.getRequestHeaders().getFirst(name); }

    public String ip() {
        if (AppConfig.trustProxyHeaders) {
            String xff = header("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        }
        var addr = ex.getSourceAddress();
        return addr == null ? "unknown" : addr.getAddress().getHostAddress();
    }

    public String userAgent() {
        String ua = header("User-Agent");
        return ua == null ? null : ua.substring(0, Math.min(ua.length(), 500));
    }

    /** JSON body as a FlexicoreHashMap (empty map for no body). */
    public FlexicoreHashMap body() {
        if (body != null) return body;
        try {
            byte[] bytes = readBody(MAX_JSON_BODY);
            String s = new String(bytes, StandardCharsets.UTF_8);
            body = s.isBlank() ? new FlexicoreHashMap() : Utils.toHashMap(s);
            return body;
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Request body must be valid JSON");
        }
    }

    public byte[] readBody(int maxBytes) {
        try (InputStream in = ex.getInputStream()) {
            byte[] buf = in.readNBytes(maxBytes + 1);
            if (buf.length > maxBytes) throw new ApiException(413, "PAYLOAD_TOO_LARGE", "Request body too large");
            return buf;
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read request body");
        }
    }

    public InputStream inputStream() { return ex.getInputStream(); }

    // ------------------------------------------------------------------ responses
    public void ok(Object data) { json(200, envelope(true, data, null, null)); }

    public void created(Object data) { json(201, envelope(true, data, null, null)); }

    public void okMessage(String message) { json(200, envelope(true, null, message, null)); }

    public void error(int status, String code, String message) { json(status, envelope(false, null, message, code)); }

    /** Flexicore convention: render a TransactionWrapper. */
    public void respond(TransactionWrapper<?> w) {
        if (w.hasErrors()) {
            int status = w.getStatusCode() >= 400 ? w.getStatusCode() : 400;
            error(status, null, w.getErrors());
        } else {
            int status = w.getStatusCode() > 0 && w.getStatusCode() < 300 ? w.getStatusCode() : 200;
            json(status, envelope(true, w.getData(), w.getMessages().isEmpty() ? null : w.getMessages(), null));
        }
    }

    private static Map<String, Object> envelope(boolean success, Object data, String message, String code) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", success);
        if (data != null) m.put("data", data);
        if (message != null) m.put(success ? "message" : "error", message);
        if (code != null) m.put("code", code);
        return m;
    }

    public void json(int status, Object payload) {
        ex.setStatusCode(status);
        ex.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json; charset=utf-8");
        ex.getResponseHeaders().put(Headers.CACHE_CONTROL, "no-store");
        ex.getResponseSender().send(Utils.toJsonString(payload), StandardCharsets.UTF_8);
    }

    public void bytes(String contentType, byte[] data, String downloadName, boolean attachment) {
        ex.setStatusCode(200);
        ex.getResponseHeaders().put(Headers.CONTENT_TYPE, contentType);
        if (downloadName != null) setDisposition(downloadName, attachment);
        ex.getResponseHeaders().put(Headers.CONTENT_LENGTH, data.length);
        ex.getResponseSender().send(java.nio.ByteBuffer.wrap(data));
    }

    public void setDisposition(String filename, boolean attachment) {
        String safe = filename.replaceAll("[\"\\\\\\r\\n]", "_");
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        ex.getResponseHeaders().put(Headers.CONTENT_DISPOSITION,
                (attachment ? "attachment" : "inline") + "; filename=\"" + safe + "\"; filename*=UTF-8''" + encoded);
    }

    public void header(String name, String value) { ex.getResponseHeaders().put(HttpString.tryFromString(name), value); }

    public OutputStream outputStream() { return ex.getOutputStream(); }

    public void redirect(String url) {
        ex.setStatusCode(302);
        ex.getResponseHeaders().put(Headers.LOCATION, url);
        ex.endExchange();
    }
}
