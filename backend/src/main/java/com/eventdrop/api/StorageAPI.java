package com.eventdrop.api;

import com.eventdrop.http.Router;
import com.eventdrop.services.StorageService;

import static com.eventdrop.http.Router.Access.*;

public final class StorageAPI {
    private StorageAPI() {}

    public static void register(Router r) {
        r.get("/v1/storage/providers", AUTH, ctx -> ctx.respond(StorageService.providers()));
        r.get("/v1/storage/connections", USER, ctx -> ctx.respond(StorageService.connections(ctx.principal(), ctx.queryLong("user_id"))));
        r.post("/v1/storage/oauth/{provider}/start", USER, ctx -> ctx.respond(StorageService.oauthStart(ctx.principal(), ctx.path("provider"), ctx.body())));
        r.get("/v1/storage/oauth/{provider}/callback", PUBLIC, ctx -> ctx.redirect(StorageService.oauthCallback(ctx.path("provider"),
                ctx.query("code"), ctx.query("state"), ctx.query("error_description") != null ? ctx.query("error_description") : ctx.query("error"))));
        r.post("/v1/storage/connections/{id}/test", USER, ctx -> ctx.respond(StorageService.test(ctx.principal(), ctx.pathLong("id"))));
        r.delete("/v1/storage/connections/{id}", USER, ctx -> ctx.respond(StorageService.disconnect(ctx.principal(), ctx.pathLong("id"),
                "true".equals(ctx.query("purge")))));
    }
}
