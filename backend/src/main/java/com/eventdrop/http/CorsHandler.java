package com.eventdrop.http;

import com.eventdrop.config.AppConfig;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.HttpString;
import io.undertow.util.Methods;

public final class CorsHandler implements HttpHandler {
    private final HttpHandler next;

    public CorsHandler(HttpHandler next) { this.next = next; }

    @Override
    public void handleRequest(HttpServerExchange ex) throws Exception {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        boolean allowed = origin != null && (AppConfig.corsAllowedOrigins.contains("*") || AppConfig.corsAllowedOrigins.contains(origin));
        if (allowed) {
            var h = ex.getResponseHeaders();
            h.put(HttpString.tryFromString("Access-Control-Allow-Origin"), origin);
            h.put(HttpString.tryFromString("Vary"), "Origin");
            h.put(HttpString.tryFromString("Access-Control-Allow-Methods"), "GET, POST, PUT, DELETE, OPTIONS");
            h.put(HttpString.tryFromString("Access-Control-Allow-Headers"),
                    "Authorization, Content-Type, X-API-Key, X-Guest-Token, Range");
            h.put(HttpString.tryFromString("Access-Control-Expose-Headers"), "Content-Range, Content-Disposition, Content-Length");
            h.put(HttpString.tryFromString("Access-Control-Max-Age"), "600");
        }
        if (Methods.OPTIONS.equals(ex.getRequestMethod())) {
            ex.setStatusCode(allowed ? 204 : 403);
            ex.endExchange();
            return;
        }
        next.handleRequest(ex);
    }
}
