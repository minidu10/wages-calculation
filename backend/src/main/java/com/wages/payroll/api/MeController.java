package com.wages.payroll.api;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.wages.payroll.db.DbSessionContext;
import com.wages.payroll.security.Role;

/**
 * Who am I, and which data scope does the database enforce for me? The {@code dbSession}
 * block is read back from PostgreSQL, proving the JWT -> RLS context wiring end to end.
 */
@RestController
@RequestMapping("/api/v1/me")
public class MeController {

    private final JdbcClient jdbc;

    public MeController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public MeResponse me(JwtAuthenticationToken authentication) {
        DbSessionContext ctx = DbSessionContext.from(authentication);
        List<String> roles = Role.fromAuthorities(authentication.getAuthorities()).stream().map(Enum::name).toList();
        DbSession db = jdbc.sql("""
                        SELECT current_setting('app.place_scope', true)      AS place_scope,
                               current_setting('app.current_place_id', true) AS place_id,
                               current_setting('app.current_user', true)     AS app_user,
                               current_user                                  AS db_role
                        """)
                .query((rs, n) -> new DbSession(rs.getString("place_scope"), rs.getString("place_id"),
                        rs.getString("app_user"), rs.getString("db_role")))
                .single();
        return new MeResponse(authentication.getName(), roles, ctx.placeId(), ctx.placeScope(), db);
    }

    public record MeResponse(String username, List<String> roles, Long placeId,
                             DbSessionContext.PlaceScope placeScope, DbSession dbSession) {
    }

    public record DbSession(String placeScope, String placeId, String appUser, String dbRole) {
    }
}
