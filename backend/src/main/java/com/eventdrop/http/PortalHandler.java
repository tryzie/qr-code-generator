package com.eventdrop.http;

import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.handlers.resource.PathResourceManager;
import io.undertow.server.handlers.resource.ResourceHandler;
import io.undertow.util.Headers;

import java.nio.file.Files;
import java.nio.file.Path;

/** Serves the built React app; unknown paths fall back to index.html (client-side routing). */
public final class PortalHandler implements HttpHandler {
    private final Path root;
    private final ResourceHandler resources;

    public PortalHandler(String directory) {
        this.root = Path.of(directory).toAbsolutePath().normalize();
        try { Files.createDirectories(root); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        this.resources = new ResourceHandler(new PathResourceManager(root, 1024 * 1024))
                .setDirectoryListingEnabled(false)
                .setWelcomeFiles("index.html");
    }

    @Override
    public void handleRequest(HttpServerExchange ex) throws Exception {
        if (!Files.exists(root.resolve("index.html"))) {
            ex.setStatusCode(503);
            ex.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
            ex.getResponseSender().send("Portal not built. Run build.sh (or `npm run build` in frontend/) first.");
            return;
        }
        String rel = ex.getRelativePath();
        Path target = root.resolve(rel.startsWith("/") ? rel.substring(1) : rel).normalize();
        boolean isFile = target.startsWith(root) && Files.isRegularFile(target);
        if (!isFile) {
            ex.setRelativePath("/index.html");
            ex.getResponseHeaders().put(Headers.CACHE_CONTROL, "no-cache");
        } else if (rel.startsWith("/assets/")) {
            ex.getResponseHeaders().put(Headers.CACHE_CONTROL, "public, max-age=31536000, immutable");
        } else {
            ex.getResponseHeaders().put(Headers.CACHE_CONTROL, "no-cache");
        }
        resources.handleRequest(ex);
    }
}
