package com.eventdrop.http;

import com.eventdrop.config.AppConfig;
import io.undertow.Handlers;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.RoutingHandler;
import io.undertow.server.handlers.BlockingHandler;
import io.undertow.util.HttpString;
import io.undertow.util.Methods;

import java.util.ArrayList;
import java.util.List;

/** Registers versioned routes with an access level; handles auth, rate limiting and error rendering. */
public final class Router {

    public enum Access {
        /** No auth, no rate limit (signed file links, health). */
        NONE,
        /** No auth. Rate limited per IP. */
        PUBLIC,
        /** Admin, host or tenant API key. */
        AUTH,
        /** Logged-in admin or host only (no API key). */
        USER,
        /** Admin only. */
        ADMIN,
        /** Admin or tenant API key. */
        ADMIN_OR_TENANT
    }

    @FunctionalInterface
    public interface Route { void handle(Ctx ctx) throws Exception; }

    private final RoutingHandler routes = Handlers.routing();
    private final List<String> listing = new ArrayList<>();

    public Router get(String path, Access a, Route r) { return add(Methods.GET, path, a, r); }
    public Router post(String path, Access a, Route r) { return add(Methods.POST, path, a, r); }
    public Router put(String path, Access a, Route r) { return add(Methods.PUT, path, a, r); }
    public Router delete(String path, Access a, Route r) { return add(Methods.DELETE, path, a, r); }

    private Router add(HttpString method, String path, Access access, Route route) {
        routes.add(method, path, new BlockingHandler(ex -> dispatch(ex, access, route)));
        listing.add(String.format("%-6s %-58s %s", method, AppConfig.restBasePath + path, access));
        return this;
    }

    public List<String> listing() { return listing; }

    public HttpHandler handler() {
        routes.setFallbackHandler(ex -> new Ctx(ex).error(404, "NOT_FOUND", "No such endpoint"));
        routes.setInvalidMethodHandler(ex -> new Ctx(ex).error(405, "METHOD_NOT_ALLOWED", "Method not allowed"));
        return routes;
    }

    private static void dispatch(HttpServerExchange ex, Access access, Route route) {
        Ctx ctx = new Ctx(ex);
        try {
            switch (access) {
                case NONE -> { }
                case PUBLIC -> RateLimiter.check("pub:" + ctx.ip(), AppConfig.publicRateLimitPerMinute);
                case AUTH -> ctx.setPrincipal(Auth.authenticate(ctx));
                case USER -> {
                    Principal p = Auth.authenticate(ctx);
                    if (p.isTenant()) throw ApiException.forbidden("This endpoint requires a user login");
                    ctx.setPrincipal(p);
                }
                case ADMIN -> {
                    Principal p = Auth.authenticate(ctx);
                    if (!p.isAdmin()) throw ApiException.forbidden("Admin only");
                    ctx.setPrincipal(p);
                }
                case ADMIN_OR_TENANT -> {
                    Principal p = Auth.authenticate(ctx);
                    if (!p.isAdmin() && !p.isTenant()) throw ApiException.forbidden("Admin or API key required");
                    ctx.setPrincipal(p);
                }
            }
            route.handle(ctx);
        } catch (ApiException e) {
            if (!ex.isResponseStarted()) ctx.error(e.status(), e.code(), e.getMessage());
        } catch (IllegalArgumentException e) {
            if (!ex.isResponseStarted()) ctx.error(400, "BAD_REQUEST", e.getMessage());
        } catch (Exception e) {
            System.err.println("[error] " + ex.getRequestMethod() + " " + ex.getRequestPath() + ": " + e);
            e.printStackTrace();
            if (!ex.isResponseStarted()) ctx.error(500, "SERVER_ERROR", "Something went wrong. Please try again.");
        }
    }
}
