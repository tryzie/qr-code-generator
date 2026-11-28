package com.eventdrop.services;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.Role;
import com.eventdrop.constants.AppConstants.UserStatus;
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
import org.mindrot.jbcrypt.BCrypt;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Admins and hosts (event owners), including time-limited host accounts. */
public final class UserService {
    private static final String USER_COLUMNS = """
            u.id, u.tenant_id, u.external_ref, u.full_name, u.email, u.phone_no, u.role, u.status, u.plan_id,
            u.account_valid_from, u.account_valid_until, u.last_login_at, u.date_created, u.date_updated,
            p.code AS plan_code, p.name AS plan_name, t.name AS tenant_name""";
    private static final String USER_FROM = " FROM like_users u LEFT JOIN like_plans p ON p.id = u.plan_id LEFT JOIN like_tenants t ON t.id = u.tenant_id ";

    private UserService() {}

    // ------------------------------------------------------------------ auth
    public static TransactionWrapper<FlexicoreHashMap> login(FlexicoreHashMap body, String ip) {
        String email = Params.required(body, "email", 150).toLowerCase();
        String password = Params.required(body, "password", 200);
        com.eventdrop.http.RateLimiter.check("login:" + ip, 20);
        com.eventdrop.http.RateLimiter.check("login:" + email, 10);

        FlexicoreHashMap user = Db.one("SELECT * FROM like_users WHERE LOWER(email) = ?", email);
        if (user == null || user.getStringValue("password_hash") == null
                || !BCrypt.checkpw(password, user.getStringValue("password_hash"))) {
            AuditService.log("ANONYMOUS", null, "LOGIN_FAILED", "user", email, null, ip);
            return Results.fail(401, "Incorrect email or password");
        }
        Auth.assertAccountUsable(user);
        Db.exec("UPDATE like_users SET last_login_at = NOW() WHERE id = ?", user.get("id"));
        AuditService.log(user.getStringValue("role"), Params.asLong(user.get("id")), "LOGIN", "user", user.get("id"), null, ip);
        return Results.ok(new FlexicoreHashMap()
                .putValue("token", Auth.issueToken(user))
                .putValue("expires_in", AppConfig.jwtExpiry.toSeconds())
                .putValue("user", view(get(Params.asLong(user.get("id"))))));
    }

    public static TransactionWrapper<FlexicoreHashMap> me(Principal p) {
        FlexicoreHashMap u = view(get(p.userId()));
        FlexicoreHashMap usage = new FlexicoreHashMap()
                .putValue("events", Db.scalar("SELECT COUNT(*) FROM like_events WHERE user_id = ? AND status <> 'ARCHIVED'", p.userId()))
                .putValue("storage_bytes", storageUsed(p.userId()));
        u.put("usage", usage);
        if (u.get("plan_id") != null) u.put("plan", Db.one("SELECT * FROM like_plans WHERE id = ?", u.get("plan_id")));
        return Results.ok(u);
    }

    public static TransactionWrapper<FlexicoreHashMap> changePassword(Principal p, FlexicoreHashMap body) {
        String current = Params.required(body, "current_password", 200);
        String next = Params.required(body, "new_password", 200);
        validatePassword(next);
        FlexicoreHashMap user = Db.one("SELECT password_hash FROM like_users WHERE id = ?", p.userId());
        if (user.getStringValue("password_hash") == null || !BCrypt.checkpw(current, user.getStringValue("password_hash"))) {
            return Results.fail(400, "Current password is incorrect");
        }
        Db.exec("UPDATE like_users SET password_hash = ? WHERE id = ?", hash(next), p.userId());
        return Results.ok(new FlexicoreHashMap().putValue("changed", true));
    }

    // ------------------------------------------------------------------ management (admin / tenant)
    public static TransactionWrapper<FlexicoreHashMap> list(Principal p, String q, String role, String status, int page, int size) {
        size = Results.pageSize(size);
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (p.isTenant()) { where.append(" AND u.tenant_id = ?"); args.add(p.tenantId()); }
        if (q != null && !q.isBlank()) {
            where.append(" AND (u.full_name ILIKE ? OR u.email ILIKE ? OR u.external_ref = ?)");
            args.add("%" + q.trim() + "%"); args.add("%" + q.trim() + "%"); args.add(q.trim());
        }
        if (role != null && !role.isBlank()) { where.append(" AND u.role = ?"); args.add(role.toUpperCase()); }
        if (status != null && !status.isBlank()) { where.append(" AND u.status = ?"); args.add(status.toUpperCase()); }
        long total = Db.scalar("SELECT COUNT(*)" + USER_FROM + where, args.toArray());
        args.add(size); args.add((long) (Math.max(page, 1) - 1) * size);
        FlexicoreArrayList rows = Db.list("SELECT " + USER_COLUMNS + USER_FROM + where + " ORDER BY u.id DESC LIMIT ? OFFSET ?", args.toArray());
        FlexicoreArrayList items = new FlexicoreArrayList();
        for (FlexicoreHashMap r : rows) items.add(view(r));
        return Results.ok(Results.page(items, total, Math.max(page, 1), size));
    }

    public static TransactionWrapper<FlexicoreHashMap> create(Principal p, FlexicoreHashMap body, String ip) {
        String fullName = Params.required(body, "full_name", 150);
        String email = Params.required(body, "email", 150).toLowerCase();
        if (!Utils.isValidEmail(email)) return Results.fail(400, "Invalid email address");
        if (Db.scalar("SELECT COUNT(*) FROM like_users WHERE LOWER(email) = ?", email) > 0) {
            return Results.fail(409, "A user with that email already exists");
        }
        Role role = Params.enumValue(body, "role", Role.class);
        if (role == null || p.isTenant()) role = Role.HOST;
        UserStatus status = Params.enumValue(body, "status", UserStatus.class);
        String password = Params.str(body, "password", 200);
        if (password != null) validatePassword(password);
        if (password == null && !p.isTenant()) return Results.fail(400, "password is required");

        Long tenantId = p.isTenant() ? p.tenantId() : Params.lng(body, "tenant_id");
        String externalRef = Params.str(body, "external_ref", 100);
        if (tenantId != null && externalRef != null
                && Db.scalar("SELECT COUNT(*) FROM like_users WHERE tenant_id = ? AND external_ref = ?", tenantId, externalRef) > 0) {
            return Results.fail(409, "A user with that external_ref already exists");
        }
        Long planId = resolvePlan(body);
        LocalDateTime from = Params.dateTime(body, "account_valid_from");
        LocalDateTime until = Params.dateTime(body, "account_valid_until");
        if (from != null && until != null && !until.isAfter(from)) return Results.fail(400, "account_valid_until must be after account_valid_from");

        String phone = Params.str(body, "phone_no");
        Long phoneNo = phone == null ? null : Utils.sanitizePhone(phone);
        if (phone != null && phoneNo == null) return Results.fail(400, "Invalid phone number");

        FlexicoreHashMap row = Db.one("""
                INSERT INTO like_users (tenant_id, external_ref, full_name, email, phone_no, password_hash, role, status, plan_id,
                                        account_valid_from, account_valid_until)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
                tenantId, externalRef, fullName, email, phoneNo, password == null ? null : hash(password), role,
                status == null ? UserStatus.ACTIVE : status, planId, from, until);
        long id = Params.asLong(row.get("id"));
        AuditService.log(p, "USER_CREATED", "user", id, Map.of("email", email, "role", role.name()), ip);
        return Results.created(view(get(id)));
    }

    public static TransactionWrapper<FlexicoreHashMap> update(Principal p, long id, FlexicoreHashMap body, String ip) {
        loadManageable(p, id);
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (Params.has(body, "full_name")) { sets.add("full_name = ?"); args.add(Params.required(body, "full_name", 150)); }
        if (Params.has(body, "email")) {
            String email = Params.required(body, "email", 150).toLowerCase();
            if (!Utils.isValidEmail(email)) return Results.fail(400, "Invalid email address");
            if (Db.scalar("SELECT COUNT(*) FROM like_users WHERE LOWER(email) = ? AND id <> ?", email, id) > 0) {
                return Results.fail(409, "A user with that email already exists");
            }
            sets.add("email = ?"); args.add(email);
        }
        if (Params.has(body, "phone_no")) {
            String phone = Params.str(body, "phone_no");
            Long phoneNo = phone == null ? null : Utils.sanitizePhone(phone);
            if (phone != null && phoneNo == null) return Results.fail(400, "Invalid phone number");
            sets.add("phone_no = ?"); args.add(phoneNo);
        }
        if (Params.has(body, "status")) {
            UserStatus st = Params.enumValue(body, "status", UserStatus.class);
            if (st == null) return Results.fail(400, "status is required");
            if (p.isAdmin() && p.userId() == id && st != UserStatus.ACTIVE) return Results.fail(400, "You cannot deactivate yourself");
            sets.add("status = ?"); args.add(st);
        }
        if (Params.has(body, "role") && p.isAdmin()) {
            Role role = Params.enumValue(body, "role", Role.class);
            if (role != null) {
                if (p.userId() == id && role != Role.ADMIN) return Results.fail(400, "You cannot remove your own admin role");
                sets.add("role = ?"); args.add(role);
            }
        }
        if (Params.has(body, "plan_id") || Params.has(body, "plan_code")) { sets.add("plan_id = ?"); args.add(resolvePlan(body)); }
        if (Params.has(body, "account_valid_from")) { sets.add("account_valid_from = ?"); args.add(Params.dateTime(body, "account_valid_from")); }
        if (Params.has(body, "account_valid_until")) { sets.add("account_valid_until = ?"); args.add(Params.dateTime(body, "account_valid_until")); }
        if (Params.has(body, "external_ref")) { sets.add("external_ref = ?"); args.add(Params.str(body, "external_ref", 100)); }
        if (Params.has(body, "tenant_id") && p.isAdmin()) { sets.add("tenant_id = ?"); args.add(Params.lng(body, "tenant_id")); }
        if (sets.isEmpty()) return Results.ok(view(get(id)));

        args.add(id);
        Db.exec("UPDATE like_users SET " + String.join(", ", sets) + " WHERE id = ?", args.toArray());
        FlexicoreHashMap updated = get(id);
        LocalDateTime from = Utils.parseDateTime(updated.get("account_valid_from"));
        LocalDateTime until = Utils.parseDateTime(updated.get("account_valid_until"));
        if (from != null && until != null && !until.isAfter(from)) {
            throw ApiException.badRequest("account_valid_until must be after account_valid_from");
        }
        AuditService.log(p, "USER_UPDATED", "user", id, body.getSpecifiedColumnsCellValues(
                new String[]{"status", "role", "plan_id", "plan_code", "account_valid_from", "account_valid_until"}), ip);
        return Results.ok(view(updated));
    }

    public static TransactionWrapper<FlexicoreHashMap> resetPassword(Principal p, long id, FlexicoreHashMap body, String ip) {
        loadManageable(p, id);
        String password = Params.required(body, "password", 200);
        validatePassword(password);
        Db.exec("UPDATE like_users SET password_hash = ? WHERE id = ?", hash(password), id);
        AuditService.log(p, "USER_PASSWORD_RESET", "user", id, null, ip);
        return Results.ok(new FlexicoreHashMap().putValue("reset", true));
    }

    /**
     * Single sign-on for integrating platforms: returns a short-lived login token and a portal URL that logs the
     * host straight into their dashboard (e.g. open it in an iframe or new tab from your own platform).
     */
    public static TransactionWrapper<FlexicoreHashMap> ssoToken(Principal p, long id, FlexicoreHashMap body) {
        FlexicoreHashMap user = loadManageable(p, id);
        FlexicoreHashMap full = Db.one("SELECT * FROM like_users WHERE id = ?", id);
        Auth.assertAccountUsable(full);
        int minutes = (int) Math.max(1, Math.min(Params.asLong(body.get("ttl_minutes"), 60L), 24 * 60));
        String token = Auth.issueToken(full, Duration.ofMinutes(minutes));
        String path = Params.str(body, "redirect_path");
        if (path == null || !path.startsWith("/")) path = "/";
        return Results.ok(new FlexicoreHashMap()
                .putValue("token", token)
                .putValue("expires_in", minutes * 60)
                .putValue("login_url", AppConfig.portalUrl() + "/sso#token=" + token + "&next=" + java.net.URLEncoder.encode(path, java.nio.charset.StandardCharsets.UTF_8))
                .putValue("user", view(user)));
    }

    public static TransactionWrapper<FlexicoreHashMap> getManageable(Principal p, long id) {
        return Results.ok(view(loadManageable(p, id)));
    }

    // ------------------------------------------------------------------ helpers
    public static FlexicoreHashMap get(long id) {
        FlexicoreHashMap u = Db.one("SELECT " + USER_COLUMNS + USER_FROM + " WHERE u.id = ?", id);
        if (u == null) throw ApiException.notFound("User not found");
        return u;
    }

    private static FlexicoreHashMap loadManageable(Principal p, long id) {
        FlexicoreHashMap u = get(id);
        if (p.isAdmin()) return u;
        if (p.isTenant() && p.tenantId().equals(Params.asLong(u.get("tenant_id"))) && "HOST".equals(u.getStringValue("role"))) return u;
        throw ApiException.notFound("User not found");
    }

    public static FlexicoreHashMap view(FlexicoreHashMap u) {
        FlexicoreHashMap v = new FlexicoreHashMap().copyFrom(u, true, "password_hash");
        v.put("account_state", accountState(u));
        return v;
    }

    /** ACTIVE | EXPIRED | NOT_YET_VALID | INACTIVE | SUSPENDED */
    public static String accountState(FlexicoreHashMap u) {
        String status = u.getStringValueOrIfNull("status", "INACTIVE");
        if (!"ACTIVE".equals(status)) return status;
        LocalDateTime now = Utils.nowUtc();
        LocalDateTime from = Utils.parseDateTime(u.get("account_valid_from"));
        LocalDateTime until = Utils.parseDateTime(u.get("account_valid_until"));
        if (from != null && now.isBefore(from)) return "NOT_YET_VALID";
        if (until != null && now.isAfter(until)) return "EXPIRED";
        return "ACTIVE";
    }

    public static long storageUsed(long userId) {
        return Db.scalar("""
                SELECT COALESCE(SUM(m.size_bytes), 0) FROM like_media m JOIN like_events e ON e.id = m.event_id
                WHERE e.user_id = ? AND m.status = 'ACTIVE'""", userId);
    }

    private static Long resolvePlan(FlexicoreHashMap body) {
        Long planId = Params.lng(body, "plan_id");
        String planCode = Params.str(body, "plan_code");
        if (planId == null && planCode != null) {
            FlexicoreHashMap plan = Db.one("SELECT id FROM like_plans WHERE code = ?", planCode.toUpperCase());
            if (plan == null) throw ApiException.badRequest("Unknown plan_code " + planCode);
            return Params.asLong(plan.get("id"));
        }
        if (planId != null && Db.scalar("SELECT COUNT(*) FROM like_plans WHERE id = ?", planId) == 0) {
            throw ApiException.badRequest("Unknown plan_id " + planId);
        }
        return planId;
    }

    private static void validatePassword(String pw) {
        if (pw.length() < 8) throw ApiException.badRequest("Password must be at least 8 characters");
    }

    private static String hash(String pw) { return BCrypt.hashpw(pw, BCrypt.gensalt(11)); }

    /** Creates the conf.xml BOOTSTRAP_ADMIN if there is no admin yet. */
    public static void bootstrapAdmin() {
        if (Db.scalar("SELECT COUNT(*) FROM like_users WHERE role = 'ADMIN'") > 0) return;
        if (AppConfig.adminEmail.isBlank() || AppConfig.adminPassword.isBlank()) {
            System.err.println("[bootstrap] No admin exists and BOOTSTRAP_ADMIN is not configured in conf.xml");
            return;
        }
        Db.exec("INSERT INTO like_users (full_name, email, password_hash, role, status, plan_id) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE', (SELECT id FROM like_plans WHERE code = 'UNLIMITED'))",
                AppConfig.adminName, AppConfig.adminEmail.toLowerCase(), hash(AppConfig.adminPassword));
        System.out.println("[bootstrap] Created admin " + AppConfig.adminEmail + " - change the password after first login.");
    }
}
