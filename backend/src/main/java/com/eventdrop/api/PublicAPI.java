package com.eventdrop.api;

import com.eventdrop.constants.AppConstants;
import com.eventdrop.http.Router;
import com.eventdrop.services.*;

import static com.eventdrop.http.Router.Access.*;

/** Endpoints used by guests from the page the QR code opens. Guest session = X-Guest-Token header. */
public final class PublicAPI {
    private PublicAPI() {}

    public static void register(Router r) {
        String gt = AppConstants.GUEST_TOKEN_HEADER;
        r.get("/v1/public/events/{token}", PUBLIC, ctx -> ctx.respond(GuestService.publicEvent(ctx.path("token"), ctx.header(gt))));
        r.get("/v1/public/events/{token}/qr", PUBLIC, ctx -> EventAPI.sendQr(ctx, EventBundle.byToken(ctx.path("token"))));
        r.post("/v1/public/events/{token}/join", PUBLIC, ctx -> ctx.respond(GuestService.join(ctx.path("token"), ctx.body(), ctx)));
        r.post("/v1/public/events/{token}/verify", PUBLIC, ctx -> ctx.respond(GuestService.verify(ctx.path("token"), ctx.body(), ctx)));
        r.post("/v1/public/events/{token}/resend-otp", PUBLIC, ctx -> ctx.respond(GuestService.resendOtp(ctx.path("token"), ctx.body(), ctx)));
        r.get("/v1/public/events/{token}/me", PUBLIC, ctx -> ctx.respond(GuestService.me(ctx.path("token"), ctx.header(gt))));

        r.post("/v1/public/events/{token}/uploads", PUBLIC, ctx -> ctx.respond(UploadService.init(ctx.path("token"), ctx.header(gt), ctx.body())));
        r.get("/v1/public/uploads/{uid}", PUBLIC, ctx -> ctx.respond(UploadService.status(ctx.path("uid"), ctx.header(gt))));
        r.put("/v1/public/uploads/{uid}/chunks/{index}", PUBLIC, ctx -> ctx.respond(UploadService.putChunk(ctx.path("uid"),
                (int) ctx.pathLong("index"), ctx.header(gt), ctx.inputStream())));
        r.post("/v1/public/uploads/{uid}/complete", PUBLIC, ctx -> ctx.respond(UploadService.complete(ctx.path("uid"), ctx.header(gt))));
        r.delete("/v1/public/uploads/{uid}", PUBLIC, ctx -> ctx.respond(UploadService.abort(ctx.path("uid"), ctx.header(gt))));

        r.get("/v1/public/events/{token}/gallery", PUBLIC, ctx -> ctx.respond(MediaService.gallery(ctx.path("token"), ctx.header(gt),
                ctx.queryInt("page", 1), ctx.queryInt("size", 40), ctx.query("tag"))));
        r.get("/v1/public/events/{token}/tags", PUBLIC, ctx -> {
            EventBundle b = EventBundle.byToken(ctx.path("token"));
            boolean joined = false;
            if (ctx.header(gt) != null) {
                try { GuestService.requireGuest(b, ctx.header(gt)); joined = true; } catch (com.eventdrop.http.ApiException ignored) { }
            }
            if (!b.galleryOpenFor(joined)) throw com.eventdrop.http.ApiException.forbidden("The gallery isn't open");
            ctx.respond(MediaService.tags(b.id(), true));
        });
        r.post("/v1/public/events/{token}/face-search", PUBLIC, ctx -> ctx.respond(MediaService.guestFaceSearch(ctx.path("token"), ctx.header(gt),
                ctx.readBody(10 * 1024 * 1024), "true".equals(ctx.query("consent")), ctx.ip())));

        // venue slideshow: its own unguessable link, polled every few seconds
        r.get("/v1/public/slideshow/{token}", PUBLIC, ctx -> ctx.respond(MediaService.slideshow(ctx.path("token"), ctx.queryLong("after_id"))));
        r.get("/v1/public/events/{token}/my-media", PUBLIC, ctx -> ctx.respond(MediaService.myMedia(ctx.path("token"), ctx.header(gt))));
        r.delete("/v1/public/events/{token}/media/{uid}", PUBLIC, ctx -> ctx.respond(MediaService.guestDelete(ctx.path("token"), ctx.header(gt), ctx.path("uid"))));

        // signed links (no auth header needed - used by <img>, <video> and downloads)
        r.get("/v1/files/media/{uid}/{variant}", NONE, ctx -> MediaService.serveFile(ctx, ctx.path("uid"), ctx.path("variant")));
        r.get("/v1/files/zip/{eventId}/{which}", NONE, ctx -> MediaService.serveZip(ctx, ctx.pathLong("eventId"), ctx.path("which")));

        r.get("/v1/health", NONE, ctx -> ctx.ok(java.util.Map.of("status", "UP", "version", AppConstants.API_VERSION)));
    }
}
