package com.wages.payroll.security;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import org.springframework.security.core.GrantedAuthority;

/**
 * Realm roles issued by Keycloak (claim {@code realm_access.roles}). Any other role in the token
 * (Keycloak defaults, marker roles such as MFA_REQUIRED) is ignored by the API.
 */
public enum Role {
    /** Mobile; locked to the JWT {@code place_id} claim and PostgreSQL RLS. */
    PLACE_MANAGER(DataScope.ASSIGNED_PLACE),
    /** Mobile/Web; trips, crews, slips. Place-scoped when a {@code place_id} claim is present. */
    TRANSPORT_MANAGER(DataScope.ASSIGNED_PLACE),
    MAIN_HR(DataScope.ALL_PLACES),
    WAGES_MAKER(DataScope.ALL_PLACES),
    FINANCE_APPROVER(DataScope.ALL_PLACES),
    /** Users, devices and system health only: zero access to payroll records. */
    SYSTEM_ADMIN(DataScope.NO_PAYROLL_DATA);

    public static final String AUTHORITY_PREFIX = "ROLE_";

    public enum DataScope { ALL_PLACES, ASSIGNED_PLACE, NO_PAYROLL_DATA }

    private final DataScope dataScope;

    Role(DataScope dataScope) {
        this.dataScope = dataScope;
    }

    public DataScope dataScope() {
        return dataScope;
    }

    public String authority() {
        return AUTHORITY_PREFIX + name();
    }

    public static Optional<Role> fromRealmRole(String name) {
        for (Role role : values()) {
            if (role.name().equals(name)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }

    public static Set<Role> fromAuthorities(Collection<? extends GrantedAuthority> authorities) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (GrantedAuthority authority : authorities) {
            String value = authority.getAuthority();
            if (value != null && value.startsWith(AUTHORITY_PREFIX)) {
                fromRealmRole(value.substring(AUTHORITY_PREFIX.length())).ifPresent(roles::add);
            }
        }
        return roles;
    }
}
