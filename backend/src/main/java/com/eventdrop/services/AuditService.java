package com.eventdrop.services;

import com.eventdrop.db.Db;
import com.eventdrop.http.Principal;
import com.eventdrop.utils.Utils;

import java.util.Map;

public final class AuditService {
    private AuditService() {}

    public static void log(Principal p, String action, String entity, Object entityId, Map<String, ?> details, String ip) {
        log(p == null ? "SYSTEM" : p.actorType(), p == null ? null : p.actorId(), action, entity, entityId, details, ip);
    }

    public static void log(String actorType, Long actorId, String action, String entity, Object entityId, Map<String, ?> details, String ip) {
        try {
            Db.exec("INSERT INTO like_audit_logs (actor_type, actor_id, action, entity, entity_id, details, ip_address) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)",
                    actorType, actorId, action, entity, entityId == null ? null : entityId.toString(),
                    details == null ? null : Utils.toJsonString(details), ip);
        } catch (Exception e) {
            System.err.println("[audit] failed: " + e.getMessage());
        }
    }
}
