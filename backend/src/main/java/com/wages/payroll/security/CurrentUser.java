package com.wages.payroll.security;

import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.wages.payroll.db.DbSessionContext;

/** Convenience accessors for the authenticated caller on this thread. */
public final class CurrentUser {

    private CurrentUser() {
    }

    private static Authentication authentication() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new IllegalStateException("no authenticated user on this thread");
        }
        return auth;
    }

    public static String username() {
        return authentication().getName();
    }

    public static Set<Role> roles() {
        return Role.fromAuthorities(authentication().getAuthorities());
    }

    public static boolean has(Role role) {
        return roles().contains(role);
    }

    /** The caller's data scope as enforced by RLS (ALL / PLACE + placeId / NONE). */
    public static DbSessionContext scope() {
        return DbSessionContext.from(authentication());
    }
}
