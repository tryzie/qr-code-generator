package com.eventdrop.http;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants;
import com.eventdrop.constants.AppConstants.PrincipalType;
import com.eventdrop.constants.AppConstants.Role;
import com.eventdrop.db.Db;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;

public final class Auth {
    private static final String ISSUER = "eventdrop";
    private static Algorithm algorithm;

    private Auth() {}

    public static void init() { algorithm = Algorithm.HMAC256(AppConfig.jwtSecret); }

    public static String issueToken(FlexicoreHashMap user) { return issueToken(user, AppConfig.jwtExpiry); }

    public static String issueToken(FlexicoreHashMap user, Duration ttl) {
        return JWT.create()
                .withIssuer(ISSUER)
                .withSubject(user.getStringValue("id"))
                .withClaim("role", user.getStringValue("role"))
                .withIssuedAt(new Date())
                .withExpiresAt(Date.from(Instant.now().plus(ttl)))
                .sign(algorithm);
    }

    /** Resolves the caller from X-API-Key (tenant) or Authorization: Bearer (user). */
    public static Principal authenticate(Ctx ctx) {
        String apiKey = ctx.header(AppConstants.API_KEY_HEADER);
        if (apiKey != null && !apiKey.isBlank()) return authenticateApiKey(apiKey.trim());

        String auth = ctx.header("Authorization");
        if (auth == null || !auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw ApiException.unauthorized("Authentication required");
        }
        DecodedJWT jwt;
        try {
            jwt = JWT.require(algorithm).withIssuer(ISSUER).build().verify(auth.substring(7).trim());
        } catch (JWTVerificationException e) {
            throw ApiException.unauthorized("Session expired. Please log in again.");
        }
        FlexicoreHashMap user = Db.one("SELECT * FROM like_users WHERE id = ?", Long.parseLong(jwt.getSubject()));
        if (user == null) throw ApiException.unauthorized("Account not found");
        assertAccountUsable(user);
        return new Principal(PrincipalType.USER, ((Number) user.get("id")).longValue(),
                Role.valueOf(user.getStringValue("role")),
                user.get("tenant_id") == null ? null : ((Number) user.get("tenant_id")).longValue(),
                user.getStringValue("full_name"), user.getStringValue("email"));
    }

    /** Account must be ACTIVE and inside its validity window. */
    public static void assertAccountUsable(FlexicoreHashMap user) {
        String status = user.getStringValueOrIfNull("status", "INACTIVE");
        if (!AppConstants.UserStatus.ACTIVE.name().equals(status)) {
            throw new ApiException(403, "ACCOUNT_" + status, "This account is " + status.toLowerCase() + ".");
        }
        LocalDateTime now = Utils.nowUtc();
        LocalDateTime from = Utils.parseDateTime(user.get("account_valid_from"));
        LocalDateTime until = Utils.parseDateTime(user.get("account_valid_until"));
        if (from != null && now.isBefore(from)) {
            throw new ApiException(403, "ACCOUNT_NOT_YET_VALID", "This account becomes active on " + Utils.isoUtc(from) + ".");
        }
        if (until != null && now.isAfter(until)) {
            throw new ApiException(403, "ACCOUNT_EXPIRED", "This account expired on " + Utils.isoUtc(until) + ".");
        }
    }

    public static boolean isAccountUsable(FlexicoreHashMap user) {
        try { assertAccountUsable(user); return true; }
        catch (ApiException e) { return false; }
    }

    // ------------------------------------------------------------------ API keys
    /** Returns {key_prefix, full_key, key_hash}. The full key is shown once and never stored. */
    public static FlexicoreHashMap generateApiKey() {
        String prefix = "edk_" + Utils.randomCode(8).toLowerCase();
        String full = prefix + "_" + Utils.randomToken(24);
        return new FlexicoreHashMap()
                .putValue("key_prefix", prefix)
                .putValue("full_key", full)
                .putValue("key_hash", Utils.sha256Hex(full));
    }

    private static Principal authenticateApiKey(String key) {
        // format: edk_<8 chars>_<secret>; the secret is base64url and may itself contain '_'
        if (!key.startsWith("edk_") || key.length() < 20 || key.charAt(12) != '_') throw ApiException.unauthorized("Invalid API key");
        String prefix = key.substring(0, 12);
        FlexicoreHashMap row = Db.one("""
                SELECT k.id, k.key_hash, k.status, k.expires_at, t.id AS tenant_id, t.name, t.status AS tenant_status
                FROM like_api_keys k JOIN like_tenants t ON t.id = k.tenant_id
                WHERE k.key_prefix = ?""", prefix);
        if (row == null || !Utils.constantTimeEquals(row.getStringValue("key_hash"), Utils.sha256Hex(key))) {
            throw ApiException.unauthorized("Invalid API key");
        }
        if (!"ACTIVE".equals(row.getStringValue("status")) || !"ACTIVE".equals(row.getStringValue("tenant_status"))) {
            throw ApiException.forbidden("API key or tenant is not active");
        }
        LocalDateTime exp = Utils.parseDateTime(row.get("expires_at"));
        if (exp != null && Utils.nowUtc().isAfter(exp)) throw ApiException.forbidden("API key expired");
        Db.exec("UPDATE like_api_keys SET last_used_at = NOW() WHERE id = ? AND (last_used_at IS NULL OR last_used_at < NOW() - INTERVAL '1 minute')",
                row.get("id"));
        return new Principal(PrincipalType.TENANT, null, null, ((Number) row.get("tenant_id")).longValue(),
                row.getStringValue("name"), null);
    }
}
