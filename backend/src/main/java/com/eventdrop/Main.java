package com.eventdrop;

import com.eventdrop.api.*;
import com.eventdrop.config.AppConfig;
import com.eventdrop.db.Db;
import com.eventdrop.db.MigrationRunner;
import com.eventdrop.http.Auth;
import com.eventdrop.http.CorsHandler;
import com.eventdrop.http.PortalHandler;
import com.eventdrop.http.Router;
import com.eventdrop.services.MediaProcessor;
import com.eventdrop.services.UserService;
import com.eventdrop.storage.LocalStorage;
import com.eventdrop.workers.BackgroundWorkers;
import io.undertow.Handlers;
import io.undertow.Undertow;
import io.undertow.UndertowOptions;
import io.undertow.server.handlers.PathHandler;
import io.undertow.util.Headers;

import java.util.TimeZone;

public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        String confPath = args.length > 0 ? args[0] : "conf.xml";

        AppConfig.load(confPath);
        LocalStorage.ensureLayout();
        Db.init();
        MigrationRunner.migrate();
        Auth.init();
        UserService.bootstrapAdmin();
        MediaProcessor.init();
        com.eventdrop.services.AiTaggingService.init();
        com.eventdrop.services.FaceService.init();

        Router router = new Router();
        AuthAPI.register(router);
        AdminAPI.register(router);
        EventAPI.register(router);
        StorageAPI.register(router);
        PublicAPI.register(router);

        PathHandler root = Handlers.path()
                .addPrefixPath(AppConfig.restBasePath, new CorsHandler(router.handler()))
                .addPrefixPath(AppConfig.portalBasePath, new PortalHandler(AppConfig.portalDirectory))
                .addExactPath("/", ex -> {
                    ex.setStatusCode(302);
                    ex.getResponseHeaders().put(Headers.LOCATION, AppConfig.portalBasePath + "/");
                    ex.endExchange();
                });

        Undertow server = Undertow.builder()
                .addHttpListener(AppConfig.restPort, AppConfig.restHost)
                .setIoThreads(AppConfig.ioThreads)
                .setWorkerThreads(AppConfig.workerThreads)
                .setServerOption(UndertowOptions.MAX_ENTITY_SIZE, AppConfig.chunkSize + (2L << 20))
                .setServerOption(UndertowOptions.ENABLE_HTTP2, true)
                .setHandler(root)
                .build();
        server.start();
        BackgroundWorkers.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            BackgroundWorkers.stop();
            server.stop();
            Db.close();
        }));

        if (AppConfig.displayEndpoints) router.listing().forEach(l -> System.out.println("  " + l));
        System.out.println("[eventdrop] API    " + AppConfig.restUrl());
        System.out.println("[eventdrop] Portal " + AppConfig.portalUrl());
    }
}
