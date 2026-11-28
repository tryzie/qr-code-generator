package com.eventdrop.api;

import com.eventdrop.db.Db;
import com.eventdrop.http.ApiException;
import com.eventdrop.http.Router;
import com.eventdrop.services.AdminService;
import com.eventdrop.services.UserService;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import static com.eventdrop.http.Router.Access.*;

/** Admin console + the endpoints an integrating platform (tenant API key) uses to manage its hosts. */
public final class AdminAPI {
    private AdminAPI() {}

    public static void register(Router r) {
        // users (admin: everyone; tenant: its own hosts)
        r.get("/v1/users", ADMIN_OR_TENANT, ctx -> ctx.respond(UserService.list(ctx.principal(), ctx.query("q"), ctx.query("role"),
                ctx.query("status"), ctx.queryInt("page", 1), ctx.queryInt("size", 25))));
        r.post("/v1/users", ADMIN_OR_TENANT, ctx -> ctx.respond(UserService.create(ctx.principal(), ctx.body(), ctx.ip())));
        r.get("/v1/users/{id}", ADMIN_OR_TENANT, ctx -> ctx.respond(UserService.getManageable(ctx.principal(), ctx.pathLong("id"))));
        r.put("/v1/users/{id}", ADMIN_OR_TENANT, ctx -> ctx.respond(UserService.update(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.post("/v1/users/{id}/reset-password", ADMIN, ctx -> ctx.respond(UserService.resetPassword(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.post("/v1/users/{id}/sso", ADMIN_OR_TENANT, ctx -> ctx.respond(UserService.ssoToken(ctx.principal(), ctx.pathLong("id"), ctx.body())));

        // plans
        r.get("/v1/plans", AUTH, ctx -> ctx.respond(AdminService.plans()));
        r.post("/v1/admin/plans", ADMIN, ctx -> ctx.respond(AdminService.savePlan(ctx.principal(), null, ctx.body(), ctx.ip())));
        r.put("/v1/admin/plans/{id}", ADMIN, ctx -> ctx.respond(AdminService.savePlan(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));

        // tenants & API keys
        r.get("/v1/admin/tenants", ADMIN, ctx -> ctx.respond(AdminService.tenants()));
        r.post("/v1/admin/tenants", ADMIN, ctx -> ctx.respond(AdminService.saveTenant(ctx.principal(), null, ctx.body(), ctx.ip())));
        r.put("/v1/admin/tenants/{id}", ADMIN, ctx -> ctx.respond(AdminService.saveTenant(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.get("/v1/admin/tenants/{id}/api-keys", ADMIN, ctx -> ctx.respond(AdminService.apiKeys(ctx.pathLong("id"))));
        r.post("/v1/admin/tenants/{id}/api-keys", ADMIN, ctx -> ctx.respond(AdminService.createApiKey(ctx.principal(), ctx.pathLong("id"), ctx.body(), ctx.ip())));
        r.delete("/v1/admin/api-keys/{id}", ADMIN, ctx -> ctx.respond(AdminService.revokeApiKey(ctx.principal(), ctx.pathLong("id"), ctx.ip())));

        // tenant self-check (verify an API key works)
        r.get("/v1/tenant/me", ADMIN_OR_TENANT, ctx -> {
            if (!ctx.principal().isTenant()) throw ApiException.badRequest("Call this with an X-API-Key");
            FlexicoreHashMap t = Db.one("SELECT id, code, name, contact_email, webhook_url, webhook_events, status FROM like_tenants WHERE id = ?",
                    ctx.principal().tenantId());
            ctx.ok(t);
        });

        // webhooks
        r.get("/v1/webhooks/deliveries", ADMIN_OR_TENANT, ctx -> ctx.respond(AdminService.webhookDeliveries(ctx.principal(),
                ctx.queryLong("tenant_id"), ctx.query("status"), ctx.queryInt("page", 1), ctx.queryInt("size", 25))));
        r.post("/v1/webhooks/deliveries/{id}/retry", ADMIN_OR_TENANT, ctx -> ctx.respond(AdminService.retryWebhook(ctx.principal(), ctx.pathLong("id"))));

        // system
        r.get("/v1/admin/stats", ADMIN, ctx -> ctx.respond(AdminService.stats()));
        r.get("/v1/admin/audit-logs", ADMIN, ctx -> ctx.respond(AdminService.auditLogs(ctx.queryInt("page", 1), ctx.queryInt("size", 50),
                ctx.query("entity"), ctx.query("entity_id"))));
    }
}
