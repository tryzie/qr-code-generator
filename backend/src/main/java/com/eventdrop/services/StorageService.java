package com.eventdrop.services;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.WebhookEvent;
import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.http.Principal;
import com.eventdrop.storage.*;
import com.eventdrop.utils.Params;
import com.eventdrop.utils.Results;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Cloud drive connections (OAuth), the background sync of uploads into them, and remote reads. */
public final class StorageService {
    private StorageService() {}

    public static TransactionWrapper<FlexicoreArrayList> providers() {
        FlexicoreArrayList out = new FlexicoreArrayList();
        out.add(new FlexicoreHashMap().putValue("code", "LOCAL").putValue("name", "This server").putValue("enabled", true));
        for (CloudProvider p : StorageRegistry.all()) {
            out.add(new FlexicoreHashMap().putValue("code", p.code().name()).putValue("name", p.displayName()).putValue("enabled", p.enabled()));
        }
        out.add(new FlexicoreHashMap().putValue("code", "ICLOUD").putValue("name", "iCloud Drive").putValue("enabled", false)
                .putValue("note", "Apple does not offer an API for third-party servers to write to iCloud Drive. Use the ZIP download, or connect Google Drive / OneDrive / Dropbox."));
        return Results.ok(out);
    }

    public static TransactionWrapper<FlexicoreArrayList> connections(Principal p, Long userId) {
        long owner = p.isAdmin() && userId != null ? userId : p.userId();
        return Db.select("""
                SELECT c.id, c.provider, c.display_name, c.account_label, c.status, c.last_error, c.date_created,
                       (SELECT COUNT(*) FROM like_event_settings s WHERE s.storage_connection_id = c.id) AS events_using,
                       (SELECT COUNT(*) FROM like_media m WHERE m.storage_connection_id = c.id AND m.sync_status = 'SYNCED' AND m.status = 'ACTIVE') AS synced_files
                FROM like_storage_connections c WHERE c.user_id = ? ORDER BY c.id DESC""", owner);
    }

    public static TransactionWrapper<FlexicoreHashMap> oauthStart(Principal p, String providerCode, FlexicoreHashMap body) {
        CloudProvider provider = StorageRegistry.get(providerCode);
        if (!provider.enabled()) return Results.fail(400, provider.displayName() + " is not configured on this server (conf.xml STORAGE)");
        FlexicoreHashMap user = Db.one("SELECT plan_id FROM like_users WHERE id = ?", p.userId());
        if (user.get("plan_id") != null) {
            FlexicoreHashMap plan = Db.one("SELECT allow_cloud_storage FROM like_plans WHERE id = ?", user.get("plan_id"));
            if (plan != null && !Params.asBool(plan.get("allow_cloud_storage"))) return Results.fail(422, "Your plan does not include cloud drive storage");
        }
        String state = Utils.randomToken(24);
        String returnPath = Params.str(body, "return_path", 300);
        if (returnPath == null || !returnPath.startsWith("/") || returnPath.startsWith("//")) returnPath = "/storage";
        Db.exec("INSERT INTO like_oauth_states (state, user_id, provider, return_url, expires_at) VALUES (?, ?, ?, ?, NOW() + INTERVAL '15 minutes')",
                state, p.userId(), provider.code(), returnPath);
        return Results.ok(new FlexicoreHashMap().putValue("authorize_url", provider.authorizeUrl(state)));
    }

    /** Returns the portal URL to redirect the browser to. */
    public static String oauthCallback(String providerCode, String code, String state, String error) {
        String base = AppConfig.portalUrl();
        FlexicoreHashMap st = state == null ? null : Db.one("SELECT * FROM like_oauth_states WHERE state = ? AND expires_at > NOW()", state);
        if (st == null) return base + "/storage?error=" + enc("The connection request expired. Please try again.");
        Db.exec("DELETE FROM like_oauth_states WHERE id = ?", st.get("id"));
        String back = base + st.getStringValueOrIfNull("return_url", "/storage");
        String sep = back.contains("?") ? "&" : "?";
        if (error != null || code == null) return back + sep + "error=" + enc(error == null ? "Access was not granted" : error);
        try {
            CloudProvider provider = StorageRegistry.get(providerCode);
            if (!provider.code().name().equals(st.getStringValue("provider"))) throw new IllegalStateException("Provider mismatch");
            FlexicoreHashMap result = provider.exchangeCode(code);
            long userId = Params.asLong(st.get("user_id"));
            String label = result.getStringValue("account_label");
            FlexicoreHashMap creds = result.getFlexicoreHashMap("credentials");
            FlexicoreHashMap existing = Db.one("SELECT id FROM like_storage_connections WHERE user_id = ? AND provider = ? AND account_label = ?",
                    userId, provider.code(), label);
            if (existing != null) {
                Db.exec("UPDATE like_storage_connections SET credentials_enc = ?, status = 'ACTIVE', last_error = NULL WHERE id = ?",
                        CloudCredentials.encrypt(creds), existing.get("id"));
            } else {
                Db.exec("INSERT INTO like_storage_connections (user_id, provider, display_name, account_label, credentials_enc) VALUES (?, ?, ?, ?, ?)",
                        userId, provider.code(), provider.displayName(), label, CloudCredentials.encrypt(creds));
            }
            AuditService.log("HOST", userId, "STORAGE_CONNECTED", "storage", provider.code().name(), Map.of("account", label), null);
            return back + sep + "connected=" + provider.code().name();
        } catch (Exception e) {
            System.err.println("[oauth] " + providerCode + " callback failed: " + e.getMessage());
            return back + sep + "error=" + enc("Could not connect: " + e.getMessage());
        }
    }

    public static TransactionWrapper<FlexicoreHashMap> test(Principal p, long id) {
        FlexicoreHashMap c = own(p, id);
        CloudProvider provider = StorageRegistry.get(c.getStringValue("provider"));
        try {
            provider.accessToken(CloudCredentials.load(id));
            Db.exec("UPDATE like_storage_connections SET status = 'ACTIVE', last_error = NULL WHERE id = ?", id);
            return Results.ok(new FlexicoreHashMap().putValue("ok", true));
        } catch (Exception e) {
            Db.exec("UPDATE like_storage_connections SET last_error = ? WHERE id = ?", e.getMessage(), id);
            return Results.fail(502, "Connection test failed: " + e.getMessage());
        }
    }

    /**
     * Disconnect: events stop sending new uploads to this drive (they fall back to local storage).
     * Credentials are kept so files that only exist in the drive stay viewable, unless purge=true.
     */
    public static TransactionWrapper<FlexicoreHashMap> disconnect(Principal p, long id, boolean purge) {
        own(p, id);
        Db.exec("UPDATE like_event_settings SET storage_connection_id = NULL WHERE storage_connection_id = ?", id);
        Db.exec("UPDATE like_media SET sync_status = 'LOCAL', sync_error = NULL WHERE storage_connection_id = ? AND sync_status IN ('PENDING','FAILED')", id);
        if (purge) Db.exec("DELETE FROM like_storage_connections WHERE id = ?", id);
        else Db.exec("UPDATE like_storage_connections SET status = 'INACTIVE' WHERE id = ?", id);
        return Results.ok(new FlexicoreHashMap().putValue("disconnected", true).putValue("purged", purge));
    }

    /** Queue the event's local-only (or failed) files for upload to the event's current drive. */
    public static TransactionWrapper<FlexicoreHashMap> syncEvent(Principal p, long eventId) {
        EventBundle b = EventService.accessible(p, eventId);
        Long connId = Params.asLong(b.settings().get("storage_connection_id"));
        if (connId == null) return Results.fail(400, "This event stores files on this server. Choose a cloud drive in its settings first.");
        FlexicoreHashMap c = Db.one("SELECT provider FROM like_storage_connections WHERE id = ?", connId);
        int n = Db.exec("""
                UPDATE like_media SET storage_connection_id = ?, storage_provider = ?, sync_status = 'PENDING', sync_attempts = 0,
                       sync_next_attempt_at = NULL, sync_error = NULL
                WHERE event_id = ? AND status = 'ACTIVE' AND local_path IS NOT NULL
                  AND (sync_status IN ('LOCAL','FAILED') OR (sync_status = 'SYNCED' AND storage_connection_id IS DISTINCT FROM ?))""",
                connId, c.getStringValue("provider"), eventId, connId);
        return Results.ok(new FlexicoreHashMap().putValue("queued", n));
    }

    // ------------------------------------------------------------------ worker
    public static void syncDue() {
        FlexicoreArrayList due = Db.list("""
                SELECT m.*, e.title, e.event_code FROM like_media m JOIN like_events e ON e.id = m.event_id
                WHERE m.sync_status = 'PENDING' AND m.status = 'ACTIVE' AND m.storage_connection_id IS NOT NULL
                  AND (m.sync_next_attempt_at IS NULL OR m.sync_next_attempt_at <= NOW())
                ORDER BY m.id LIMIT 10""");
        for (FlexicoreHashMap m : due) syncOne(m);
    }

    private static void syncOne(FlexicoreHashMap m) {
        long connId = Params.asLong(m.get("storage_connection_id"));
        int attempts = ((Number) m.get("sync_attempts")).intValue() + 1;
        try {
            FlexicoreHashMap conn = Db.one("SELECT * FROM like_storage_connections WHERE id = ?", connId);
            if (conn == null || !"ACTIVE".equals(conn.getStringValue("status"))) throw new IllegalStateException("Cloud drive is disconnected");
            String lp = m.getStringValue("local_path");
            if (lp == null || !Files.exists(LocalStorage.resolve(lp))) throw new IllegalStateException("Local file missing");
            Path file = LocalStorage.resolve(lp);
            CloudProvider provider = StorageRegistry.get(conn.getStringValue("provider"));
            EventBundle b = EventBundle.byId(Params.asLong(m.get("event_id")));
            String name = Utils.sanitizeFilename(m.getStringValueOrIfNull("original_filename", "file"));
            name = m.getStringValue("media_uid").substring(4, 10) + "_" + name;
            String ref = provider.upload(CloudCredentials.load(connId), EventService.folderName(b), name, m.getStringValue("mime_type"), file);

            boolean keep = AppConfig.keepLocalCopyAfterSync;
            Db.exec("UPDATE like_media SET sync_status = 'SYNCED', remote_ref = ?, storage_provider = ?, sync_attempts = ?, sync_error = NULL"
                    + (keep ? "" : ", local_path = NULL") + " WHERE id = ?", ref, provider.code(), attempts, m.get("id"));
            if (!keep) LocalStorage.deleteQuietly(file);
            Db.exec("UPDATE like_storage_connections SET last_error = NULL WHERE id = ? AND last_error IS NOT NULL", connId);

            Map<String, Object> data = EventService.webhookData(b);
            data.put("media_uid", m.getStringValue("media_uid"));
            data.put("provider", provider.code().name());
            WebhookService.enqueue(b.tenantId(), WebhookEvent.MEDIA_SYNCED, data);
        } catch (Exception e) {
            boolean giveUp = attempts >= AppConfig.syncMaxAttempts;
            long delay = Math.min(6 * 3600, 60L * (1L << Math.min(attempts, 10)));
            String err = e.getClass().getSimpleName() + ": " + e.getMessage();
            Db.exec("UPDATE like_media SET sync_status = ?, sync_attempts = ?, sync_error = ?, sync_next_attempt_at = NOW() + (? || ' seconds')::interval WHERE id = ?",
                    giveUp ? "FAILED" : "PENDING", attempts, err, String.valueOf(delay), m.get("id"));
            Db.exec("UPDATE like_storage_connections SET last_error = ? WHERE id = ?", err, connId);
            System.err.println("[sync] " + m.getStringValue("media_uid") + " attempt " + attempts + " failed: " + err);
        }
    }

    public static RemoteStream openRemote(FlexicoreHashMap m, String range) throws Exception {
        Long connId = Params.asLong(m.get("storage_connection_id"));
        if (connId == null) throw ApiException.notFound("File is not available");
        FlexicoreHashMap conn = Db.one("SELECT provider FROM like_storage_connections WHERE id = ?", connId);
        if (conn == null) throw ApiException.notFound("File is not available (cloud drive removed)");
        return StorageRegistry.get(conn.getStringValue("provider")).download(CloudCredentials.load(connId), m.getStringValue("remote_ref"), range);
    }

    public static void deleteRemoteQuietly(FlexicoreHashMap m) {
        try {
            Long connId = Params.asLong(m.get("storage_connection_id"));
            if (connId == null) return;
            FlexicoreHashMap conn = Db.one("SELECT provider, status FROM like_storage_connections WHERE id = ?", connId);
            if (conn == null) return;
            StorageRegistry.get(conn.getStringValue("provider")).delete(CloudCredentials.load(connId), m.getStringValue("remote_ref"));
        } catch (Exception e) {
            System.err.println("[storage] remote delete failed for " + m.getStringValue("media_uid") + ": " + e.getMessage());
        }
    }

    private static FlexicoreHashMap own(Principal p, long id) {
        FlexicoreHashMap c = Db.one("SELECT * FROM like_storage_connections WHERE id = ?", id);
        if (c == null || (!p.isAdmin() && Params.asLong(c.get("user_id")) != p.userId())) throw ApiException.notFound("Connection not found");
        return c;
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
