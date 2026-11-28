package com.eventdrop.http;

import com.eventdrop.constants.AppConstants.PrincipalType;
import com.eventdrop.constants.AppConstants.Role;

/**
 * Who is calling.
 * USER   - a logged-in admin or host (JWT). userId is set.
 * TENANT - an integrating platform (API key). tenantId is set, userId is null.
 */
public record Principal(PrincipalType type, Long userId, Role role, Long tenantId, String name, String email) {
    public boolean isAdmin() { return type == PrincipalType.USER && role == Role.ADMIN; }
    public boolean isHost() { return type == PrincipalType.USER && role == Role.HOST; }
    public boolean isTenant() { return type == PrincipalType.TENANT; }
    public String actorType() { return isTenant() ? "TENANT" : role.name(); }
    public Long actorId() { return isTenant() ? tenantId : userId; }
}
