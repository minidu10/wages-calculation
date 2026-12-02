package com.wages.payroll.db;

import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.wages.payroll.security.Role;

/**
 * The PostgreSQL session variables that drive Row-Level Security and audit attribution.
 *
 * @param placeScope {@link PlaceScope#ALL} for Head Office payroll roles, {@link PlaceScope#PLACE}
 *                   for field managers with a valid {@code place_id} claim, otherwise
 *                   {@link PlaceScope#NONE} (fail closed: RLS tables return no rows).
 * @param placeId    the JWT {@code place_id} claim when {@code placeScope == PLACE}
 * @param actor      username recorded in {@code audit_logs.actor}
 */
public record DbSessionContext(PlaceScope placeScope, Long placeId, String actor) {

    public static final DbSessionContext ANONYMOUS = new DbSessionContext(PlaceScope.NONE, null, null);

    public enum PlaceScope {
        ALL, PLACE, NONE;

        /** Value written to {@code app.place_scope}; NONE is the empty string. */
        public String settingValue() {
            return this == NONE ? "" : name();
        }
    }

    public static DbSessionContext from(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken jwtAuth) || !jwtAuth.isAuthenticated()) {
            return ANONYMOUS;
        }
        String actor = jwtAuth.getName();
        Set<Role> roles = Role.fromAuthorities(jwtAuth.getAuthorities());

        if (roles.stream().anyMatch(r -> r.dataScope() == Role.DataScope.ALL_PLACES)) {
            return new DbSessionContext(PlaceScope.ALL, null, actor);
        }
        if (roles.stream().anyMatch(r -> r.dataScope() == Role.DataScope.ASSIGNED_PLACE)) {
            Long placeId = parsePlaceId(jwtAuth.getToken().getClaims().get("place_id"));
            if (placeId != null) {
                return new DbSessionContext(PlaceScope.PLACE, placeId, actor);
            }
        }
        return new DbSessionContext(PlaceScope.NONE, null, actor);
    }

    /** Accepts a positive integral number or numeric string; anything else yields null. */
    static Long parsePlaceId(Object claim) {
        long value;
        if (claim instanceof Integer || claim instanceof Long || claim instanceof Short) {
            value = ((Number) claim).longValue();
        } else if (claim instanceof String s && s.matches("\\d{1,18}")) {
            value = Long.parseLong(s);
        } else {
            return null;
        }
        return value > 0 ? value : null;
    }
}
