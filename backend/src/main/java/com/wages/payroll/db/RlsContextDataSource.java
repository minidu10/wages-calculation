package com.wages.payroll.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Stamps the caller's {@link DbSessionContext} onto every pooled connection at checkout:
 * {@code app.place_scope}, {@code app.current_place_id}, {@code app.current_user}.
 * <p>
 * All three values are overwritten on every checkout (empty when there is no authenticated
 * caller), so context can never leak from one request to the next through the pool.
 * Settings are session-level and applied while the connection is still in auto-commit mode
 * (Hikari default — do not set {@code spring.datasource.hikari.auto-commit=false}), so a later
 * transaction rollback cannot revert them.
 */
public class RlsContextDataSource extends DelegatingDataSource {

    static final String APPLY_SQL = """
            SELECT set_config('app.place_scope', ?, false),
                   set_config('app.current_place_id', ?, false),
                   set_config('app.current_user', ?, false)
            """;

    public RlsContextDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return apply(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return apply(super.getConnection(username, password));
    }

    private static Connection apply(Connection connection) throws SQLException {
        DbSessionContext ctx = DbSessionContext.from(SecurityContextHolder.getContext().getAuthentication());
        try (PreparedStatement ps = connection.prepareStatement(APPLY_SQL)) {
            ps.setString(1, ctx.placeScope().settingValue());
            ps.setString(2, ctx.placeId() == null ? "" : ctx.placeId().toString());
            ps.setString(3, ctx.actor() == null ? "" : ctx.actor());
            ps.execute();
            return connection;
        } catch (SQLException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }
}
