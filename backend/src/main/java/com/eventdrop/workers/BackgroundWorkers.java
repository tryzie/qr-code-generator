package com.eventdrop.workers;

import com.eventdrop.db.Db;
import com.eventdrop.http.RateLimiter;
import com.eventdrop.services.StorageService;
import com.eventdrop.services.UploadService;
import com.eventdrop.services.WebhookService;
import com.eventdrop.storage.LocalStorage;

import java.nio.file.Files;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Cloud sync, webhook delivery and housekeeping. Each job runs on its own thread so a slow upload can't block webhooks. */
public final class BackgroundWorkers {
    private static ScheduledExecutorService pool;

    private BackgroundWorkers() {}

    public static void start() {
        pool = Executors.newScheduledThreadPool(5, r -> {
            Thread t = new Thread(r, "eventdrop-worker");
            t.setDaemon(true);
            return t;
        });
        pool.scheduleWithFixedDelay(safe("cloud-sync", StorageService::syncDue), 10, 5, TimeUnit.SECONDS);
        pool.scheduleWithFixedDelay(safe("webhooks", WebhookService::deliverDue), 5, 5, TimeUnit.SECONDS);
        pool.scheduleWithFixedDelay(safe("ai-tagging", com.eventdrop.services.AiTaggingService::tagDue), 8, 3, TimeUnit.SECONDS);
        pool.scheduleWithFixedDelay(safe("face-index", com.eventdrop.services.FaceService::indexDue), 9, 3, TimeUnit.SECONDS);
        pool.scheduleWithFixedDelay(safe("housekeeping", BackgroundWorkers::housekeeping), 1, 10, TimeUnit.MINUTES);
    }

    public static void stop() { if (pool != null) pool.shutdownNow(); }

    private static void housekeeping() {
        UploadService.cleanupExpired();
        RateLimiter.cleanup();
        Db.exec("DELETE FROM like_oauth_states WHERE expires_at < NOW()");
        Db.exec("DELETE FROM like_otps WHERE expires_at < NOW() - INTERVAL '1 day'");
        try (var files = Files.list(LocalStorage.workDir())) {
            Instant cutoff = Instant.now().minus(1, ChronoUnit.DAYS);
            files.filter(f -> {
                try { return Files.getLastModifiedTime(f).toInstant().isBefore(cutoff); } catch (Exception e) { return false; }
            }).forEach(LocalStorage::deleteQuietly);
        } catch (Exception ignored) {
        }
    }

    private static Runnable safe(String name, Runnable r) {
        return () -> {
            try { r.run(); }
            catch (Throwable t) { System.err.println("[worker:" + name + "] " + t); }
        };
    }
}
