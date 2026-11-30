package com.eventdrop.api;

import com.eventdrop.http.Router;
import com.eventdrop.services.*;
import com.eventdrop.utils.Params;

import java.nio.charset.StandardCharsets;

import static com.eventdrop.http.Router.Access.*;

public final class EventAPI {
    private EventAPI() {}

    public static void register(Router r) {
        r.get("/v1/events", AUTH, ctx -> ctx.respond(EventService.list(ctx.principal(), ctx.query("status"), ctx.queryLong("user_id"),
                ctx.query("q"), ctx.query("external_ref"), ctx.queryInt("page", 1), ctx.queryInt("size", 25))));
        r.post("/v1/events", AUTH, ctx -> ctx.respond(EventService.create(ctx.principal(), ctx.body(), ctx.ip())));
        r.get("/v1/events/{id}", AUTH, ctx -> ctx.respond(EventService.get(ctx.principal(), ctx.pathLong("id"))));
        r.put("/v1/events/{id}", AUTH, ctx -> ctx.respond(EventService.update(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.put("/v1/events/{id}/settings", AUTH, ctx -> ctx.respond(EventService.updateSettings(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.post("/v1/events/{id}/status", AUTH, ctx -> ctx.respond(EventService.setStatus(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.post("/v1/events/{id}/rotate-slideshow-token", AUTH, ctx -> ctx.respond(EventService.rotateSlideshowToken(ctx.principal(), ctx.pathLong("id"), ctx.ip())));
        r.post("/v1/events/{id}/rotate-token", AUTH, ctx -> ctx.respond(EventService.rotateToken(ctx.principal(), ctx.pathLong("id"), ctx.ip())));
        r.delete("/v1/events/{id}", AUTH, ctx -> ctx.respond(EventService.purge(ctx.principal(), ctx.pathLong("id"), ctx.ip())));
        r.get("/v1/events/{id}/stats", AUTH, ctx -> {
            EventService.accessible(ctx.principal(), ctx.pathLong("id"));
            ctx.ok(EventService.stats(ctx.pathLong("id")));
        });

        // QR & printables
        r.get("/v1/events/{id}/qr", AUTH, ctx -> {
            EventBundle b = EventService.accessible(ctx.principal(), ctx.pathLong("id"));
            sendQr(ctx, b);
        });
        r.get("/v1/events/{id}/poster", AUTH, ctx -> {
            EventBundle b = EventService.accessible(ctx.principal(), ctx.pathLong("id"));
            String layout = ctx.query("layout") == null ? "a4" : ctx.query("layout");
            ctx.bytes("application/pdf", PosterService.poster(b, layout),
                    b.event().getStringValue("event_code") + "-" + layout + ".pdf", "1".equals(ctx.query("download")));
        });

        // media
        r.get("/v1/events/{id}/media", AUTH, ctx -> ctx.respond(MediaService.listForHost(ctx.principal(), ctx.pathLong("id"), ctx)));
        r.post("/v1/events/{id}/media/moderate", AUTH, ctx -> ctx.respond(MediaService.moderate(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.post("/v1/events/{id}/media/delete", AUTH, ctx -> ctx.respond(MediaService.delete(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.post("/v1/events/{id}/media/download-link", AUTH, ctx -> ctx.respond(MediaService.zipLink(ctx.principal(), ctx.pathLong("id"), ctx.body())));
        r.get("/v1/events/{id}/tags", AUTH, ctx -> {
            EventService.accessible(ctx.principal(), ctx.pathLong("id"));
            ctx.respond(MediaService.tags(ctx.pathLong("id"), false));
        });
        r.post("/v1/events/{id}/ai/retag", AUTH, ctx -> {
            EventBundle b = EventService.accessible(ctx.principal(), ctx.pathLong("id"));
            if (!b.aiTaggingOn()) throw com.eventdrop.http.ApiException.badRequest("Turn on AI tagging for this event first");
            ctx.ok(java.util.Map.of("queued", AiTaggingService.queueEvent(b.id())));
        });
        r.post("/v1/events/{id}/face-search", AUTH, ctx -> ctx.respond(MediaService.hostFaceSearch(ctx.principal(), ctx.pathLong("id"),
                ctx.readBody(10 * 1024 * 1024), ctx.ip())));
        r.post("/v1/events/{id}/storage/sync", AUTH, ctx -> ctx.respond(StorageService.syncEvent(ctx.principal(), ctx.pathLong("id"))));

        // guests
        r.get("/v1/events/{id}/guests", AUTH, ctx -> ctx.respond(GuestService.list(ctx.principal(), ctx.pathLong("id"), ctx.query("q"),
                ctx.queryInt("page", 1), ctx.queryInt("size", 50))));
        r.post("/v1/events/{id}/guests/{guestId}/block", AUTH, ctx -> ctx.respond(GuestService.setBlocked(ctx.principal(), ctx.pathLong("id"),
                ctx.pathLong("guestId"), !Boolean.FALSE.equals(Params.bool(ctx.body(), "blocked")), ctx.ip())));
    }

    static void sendQr(com.eventdrop.http.Ctx ctx, EventBundle b) throws Exception {
        String color = ctx.query("color");
        if (color != null && !color.matches("^#?[0-9a-fA-F]{6}$")) color = null;
        if (color != null && !color.startsWith("#")) color = "#" + color;
        String name = b.event().getStringValue("event_code") + "-qr";
        boolean dl = "1".equals(ctx.query("download"));
        if ("svg".equalsIgnoreCase(ctx.query("format"))) {
            ctx.bytes("image/svg+xml", QRService.svg(b.uploadUrl(), color).getBytes(StandardCharsets.UTF_8), name + ".svg", dl);
        } else {
            ctx.bytes("image/png", QRService.png(b.uploadUrl(), ctx.queryInt("size", 600), color), name + ".png", dl);
        }
    }
}
