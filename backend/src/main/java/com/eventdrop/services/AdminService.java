package com.eventdrop.services;

import com.eventdrop.config.AESUtils;
import com.eventdrop.constants.AppConstants.GeneralStatus;
import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.http.Auth;
import com.eventdrop.http.Principal;
import com.eventdrop.utils.Params;
import com.eventdrop.utils.Results;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Plans, tenants (integrating platforms), API keys, webhook log and system stats. */
public final class AdminService {
    private AdminService() {}

    // ------------------------------------------------------------------ plans
    public static TransactionWrapper<FlexicoreArrayList> plans() {
        return Db.select("""
                SELECT p.*, (SELECT COUNT(*) FROM like_users u WHERE u.plan_id = p.id) AS users
                FROM like_plans p ORDER BY p.id""");
    }

    public static TransactionWrapper<FlexicoreHashMap> savePlan(Principal p, Long id, FlexicoreHashMap b, String ip) {
        if (id == null) {
            String code = Params.required(b, "code", 50).toUpperCase().replaceAll("[^A-Z0-9_]", "_");
            if (Db.scalar("SELECT COUNT(*) FROM like_plans WHERE code = ?", code) > 0) return Results.fail(409, "Plan code already exists");
            FlexicoreHashMap row = Db.one("""
                    INSERT INTO like_plans (code, name, description, max_events, max_storage_bytes, max_file_size_bytes,
                                            max_guests_per_event, allow_video, allow_cloud_storage, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING *""",
                    code, Params.required(b, "name", 100), Params.str(b, "description", 1000),
                    Params.integer(b, "max_events"), Params.limit(b, "max_storage_bytes"), Params.limit(b, "max_file_size_bytes"),
                    Params.integer(b, "max_guests_per_event"),
                    b.get("allow_video") == null || Params.bool(b, "allow_video"),
                    b.get("allow_cloud_storage") == null || Params.bool(b, "allow_cloud_storage"),
                    statusOr(b, GeneralStatus.ACTIVE));
            AuditService.log(p, "PLAN_CREATED", "plan", row.get("id"), null, ip);
            return Results.created(row);
        }
        if (Db.scalar("SELECT COUNT(*) FROM like_plans WHERE id = ?", id) == 0) return Results.fail(404, "Plan not found");
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (b.containsKey("name")) { sets.add("name = ?"); args.add(Params.required(b, "name", 100)); }
        if (b.containsKey("description")) { sets.add("description = ?"); args.add(Params.str(b, "description", 1000)); }
        for (String k : new String[]{"max_events", "max_guests_per_event"}) {
            if (b.containsKey(k)) { sets.add(k + " = ?"); args.add(Params.integer(b, k)); }
        }
        for (String k : new String[]{"max_storage_bytes", "max_file_size_bytes"}) {
            if (b.containsKey(k)) { sets.add(k + " = ?"); args.add(Params.limit(b, k)); }
        }
        for (String k : new String[]{"allow_video", "allow_cloud_storage"}) {
            if (b.containsKey(k)) { sets.add(k + " = ?"); args.add(Boolean.TRUE.equals(Params.bool(b, k))); }
        }
        if (b.containsKey("status")) { sets.add("status = ?"); args.add(statusOr(b, GeneralStatus.ACTIVE)); }
        if (!sets.isEmpty()) {
            args.add(id);
            Db.exec("UPDATE like_plans SET " + String.join(", ", sets) + " WHERE id = ?", args.toArray());
            AuditService.log(p, "PLAN_UPDATED", "plan", id, null, ip);
        }
        return Results.ok(Db.one("SELECT * FROM like_plans WHERE id = ?", id));
    }

    // ------------------------------------------------------------------ tenants
    public static TransactionWrapper<FlexicoreArrayList> tenants() {
        FlexicoreArrayList rows = Db.list("""
                SELECT t.id, t.code, t.name, t.contact_email, t.webhook_url, t.webhook_events, t.status, t.date_created,
                       (t.webhook_secret_enc IS NOT NULL) AS has_webhook_secret,
                       (SELECT COUNT(*) FROM like_users u WHERE u.tenant_id = t.id) AS users,
                       (SELECT COUNT(*) FROM like_events e WHERE e.tenant_id = t.id) AS events,
                       (SELECT COUNT(*) FROM like_api_keys k WHERE k.tenant_id = t.id AND k.status = 'ACTIVE') AS active_keys
                FROM like_tenants t ORDER BY t.id DESC""");
        return Results.ok(rows);
    }

    public static TransactionWrapper<FlexicoreHashMap> saveTenant(Principal p, Long id, FlexicoreHashMap b, String ip) {
        String webhookUrl = Params.str(b, "webhook_url", 500);
        if (webhookUrl != null && !webhookUrl.matches("^https?://.+")) return Results.fail(400, "webhook_url must start with http:// or https://");
        String contact = Params.str(b, "contact_email", 150);
        if (contact != null && !Utils.isValidEmail(contact)) return Results.fail(400, "Invalid contact_email");

        FlexicoreHashMap out = new FlexicoreHashMap();
        if (id == null) {
            String code = Params.str(b, "code", 50);
            code = (code == null ? Params.required(b, "name", 150) : code).toUpperCase().replaceAll("[^A-Z0-9_]", "_");
            if (Db.scalar("SELECT COUNT(*) FROM like_tenants WHERE code = ?", code) > 0) return Results.fail(409, "Tenant code already exists");
            String secret = "whsec_" + Utils.randomToken(24);
            FlexicoreHashMap row = Db.one("""
                    INSERT INTO like_tenants (code, name, contact_email, webhook_url, webhook_secret_enc, webhook_events, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id""",
                    code, Params.required(b, "name", 150), contact, webhookUrl, AESUtils.encrypt(secret),
                    Params.str(b, "webhook_events") == null ? "*" : Params.str(b, "webhook_events", 500),
                    statusOr(b, GeneralStatus.ACTIVE));
            id = Params.asLong(row.get("id"));
            out.put("webhook_secret", secret);
            AuditService.log(p, "TENANT_CREATED", "tenant", id, null, ip);
        } else {
            if (Db.scalar("SELECT COUNT(*) FROM like_tenants WHERE id = ?", id) == 0) return Results.fail(404, "Tenant not found");
            List<String> sets = new ArrayList<>();
            List<Object> args = new ArrayList<>();
            if (b.containsKey("name")) { sets.add("name = ?"); args.add(Params.required(b, "name", 150)); }
            if (b.containsKey("contact_email")) { sets.add("contact_email = ?"); args.add(contact); }
            if (b.containsKey("webhook_url")) { sets.add("webhook_url = ?"); args.add(webhookUrl); }
            if (b.containsKey("webhook_events")) {
                sets.add("webhook_events = ?");
                args.add(Params.str(b, "webhook_events") == null ? "*" : Params.str(b, "webhook_events", 500));
            }
            if (b.containsKey("status")) { sets.add("status = ?"); args.add(statusOr(b, GeneralStatus.ACTIVE)); }
            if (Boolean.TRUE.equals(Params.bool(b, "rotate_webhook_secret"))) {
                String secret = "whsec_" + Utils.randomToken(24);
                sets.add("webhook_secret_enc = ?");
                args.add(AESUtils.encrypt(secret));
                out.put("webhook_secret", secret);
            }
            if (!sets.isEmpty()) {
                args.add(id);
                Db.exec("UPDATE like_tenants SET " + String.join(", ", sets) + " WHERE id = ?", args.toArray());
                AuditService.log(p, "TENANT_UPDATED", "tenant", id, null, ip);
            }
        }
        long tid = id;
        out.put("tenant", tenants().getData().stream().filter(t -> Params.asLong(t.get("id")) == tid).findFirst().orElse(null));
        return Results.ok(out);
    }

    // ------------------------------------------------------------------ API keys
    public static TransactionWrapper<FlexicoreArrayList> apiKeys(long tenantId) {
        return Db.select("""
                SELECT id, tenant_id, name, key_prefix, status, expires_at, last_used_at, date_created
                FROM like_api_keys WHERE tenant_id = ? ORDER BY id DESC""", tenantId);
    }

    public static TransactionWrapper<FlexicoreHashMap> createApiKey(Principal p, long tenantId, FlexicoreHashMap b, String ip) {
        if (Db.scalar("SELECT COUNT(*) FROM like_tenants WHERE id = ?", tenantId) == 0) return Results.fail(404, "Tenant not found");
        FlexicoreHashMap key = Auth.generateApiKey();
        FlexicoreHashMap row = Db.one("""
                INSERT INTO like_api_keys (tenant_id, name, key_prefix, key_hash, expires_at)
                VALUES (?, ?, ?, ?, ?) RETURNING id, tenant_id, name, key_prefix, status, expires_at, date_created""",
                tenantId, Params.str(b, "name", 100) == null ? "Default" : Params.str(b, "name", 100),
                key.get("key_prefix"), key.get("key_hash"), Params.dateTime(b, "expires_at"));
        row.put("api_key", key.getStringValue("full_key"));
        AuditService.log(p, "API_KEY_CREATED", "api_key", row.get("id"), Map.of("tenant_id", tenantId), ip);
        return Results.created(row);
    }

    public static TransactionWrapper<FlexicoreHashMap> revokeApiKey(Principal p, long keyId, String ip) {
        int n = Db.exec("UPDATE like_api_keys SET status = 'INACTIVE' WHERE id = ?", keyId);
        if (n == 0) return Results.fail(404, "API key not found");
        AuditService.log(p, "API_KEY_REVOKED", "api_key", keyId, null, ip);
        return Results.ok(new FlexicoreHashMap().putValue("revoked", true));
    }

    // ------------------------------------------------------------------ webhooks
    public static TransactionWrapper<FlexicoreHashMap> webhookDeliveries(Principal p, Long tenantId, String status, int page, int size) {
        if (p.isTenant()) tenantId = p.tenantId();
        size = Results.pageSize(size);
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (tenantId != null) { where.append(" AND tenant_id = ?"); args.add(tenantId); }
        if (status != null && !status.isBlank()) { where.append(" AND status = ?"); args.add(status.toUpperCase()); }
        long total = Db.scalar("SELECT COUNT(*) FROM like_webhook_deliveries" + where, args.toArray());
        args.add(size); args.add((long) (Math.max(1, page) - 1) * size);
        FlexicoreArrayList rows = Db.list("SELECT id, delivery_uid, tenant_id, event_type, payload, status, attempts, next_attempt_at, response_code, last_error, date_created FROM like_webhook_deliveries"
                + where + " ORDER BY id DESC LIMIT ? OFFSET ?", args.toArray());
        for (FlexicoreHashMap r : rows) r.put("payload", Utils.toHashMap(r.getStringValue("payload")));
        return Results.ok(Results.page(rows, total, Math.max(1, page), size));
    }

    public static TransactionWrapper<FlexicoreHashMap> retryWebhook(Principal p, long id) {
        FlexicoreHashMap d = Db.one("SELECT tenant_id FROM like_webhook_deliveries WHERE id = ?", id);
        if (d == null || (p.isTenant() && !p.tenantId().equals(Params.asLong(d.get("tenant_id"))))) {
            return Results.fail(404, "Delivery not found");
        }
        WebhookService.retry(id);
        return Results.ok(new FlexicoreHashMap().putValue("queued", true));
    }

    // ------------------------------------------------------------------ stats
    public static TransactionWrapper<FlexicoreHashMap> stats() {
        return Results.ok(Db.one("""
                SELECT (SELECT COUNT(*) FROM like_users WHERE role = 'HOST') AS hosts,
                       (SELECT COUNT(*) FROM like_users WHERE role = 'HOST' AND account_valid_until < NOW()) AS expired_hosts,
                       (SELECT COUNT(*) FROM like_events WHERE status <> 'ARCHIVED') AS events,
                       (SELECT COUNT(*) FROM like_events WHERE status = 'ACTIVE') AS active_events,
                       (SELECT COUNT(*) FROM like_guests) AS guests,
                       (SELECT COUNT(*) FROM like_media WHERE status = 'ACTIVE') AS media,
                       (SELECT COALESCE(SUM(size_bytes), 0) FROM like_media WHERE status = 'ACTIVE') AS storage_bytes,
                       (SELECT COUNT(*) FROM like_media WHERE sync_status = 'FAILED') AS sync_failures,
                       (SELECT COUNT(*) FROM like_webhook_deliveries WHERE status = 'FAILED') AS webhook_failures,
                       (SELECT COUNT(*) FROM like_tenants) AS tenants"""));
    }

    public static TransactionWrapper<FlexicoreHashMap> auditLogs(int page, int size, String entity, String entityId) {
        size = Results.pageSize(size);
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (entity != null) { where.append(" AND entity = ?"); args.add(entity); }
        if (entityId != null) { where.append(" AND entity_id = ?"); args.add(entityId); }
        long total = Db.scalar("SELECT COUNT(*) FROM like_audit_logs" + where, args.toArray());
        args.add(size); args.add((long) (Math.max(1, page) - 1) * size);
        FlexicoreArrayList rows = Db.list("SELECT * FROM like_audit_logs" + where + " ORDER BY id DESC LIMIT ? OFFSET ?", args.toArray());
        for (FlexicoreHashMap r : rows) if (r.get("details") != null) r.put("details", Utils.toHashMap(r.getStringValue("details")));
        return Results.ok(Results.page(rows, total, Math.max(1, page), size));
    }

    private static GeneralStatus statusOr(FlexicoreHashMap b, GeneralStatus def) {
        GeneralStatus s = Params.enumValue(b, "status", GeneralStatus.class);
        return s == null ? def : s;
    }

    static void requireExists(String table, long id, String label) {
        if (Db.scalar("SELECT COUNT(*) FROM " + table + " WHERE id = ?", id) == 0) throw ApiException.notFound(label + " not found");
    }
}
