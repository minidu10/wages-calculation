package com.wages.payroll.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

import com.wages.payroll.db.DbSessionContext.PlaceScope;
import com.wages.payroll.security.SecurityConfig;

class DbSessionContextTest {

    private static Authentication auth(Object placeId, String... roles) {
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("sub-1")
                .claim("preferred_username", "user1")
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        if (placeId != null) {
            jwt.claim("place_id", placeId);
        }
        return SecurityConfig.keycloakJwtAuthenticationConverter().convert(jwt.build());
    }

    @Test
    void headOfficeRolesGetAllPlaces() {
        for (String role : List.of("MAIN_HR", "WAGES_MAKER", "FINANCE_APPROVER")) {
            DbSessionContext ctx = DbSessionContext.from(auth(null, role));
            assertThat(ctx.placeScope()).as(role).isEqualTo(PlaceScope.ALL);
            assertThat(ctx.actor()).isEqualTo("user1");
        }
    }

    @Test
    void fieldManagersAreLockedToTheirPlaceClaim() {
        assertThat(DbSessionContext.from(auth(12L, "PLACE_MANAGER")))
                .isEqualTo(new DbSessionContext(PlaceScope.PLACE, 12L, "user1"));
        assertThat(DbSessionContext.from(auth("5", "TRANSPORT_MANAGER")).placeId()).isEqualTo(5L);
    }

    @Test
    void failsClosed() {
        assertThat(DbSessionContext.from(null)).isEqualTo(DbSessionContext.ANONYMOUS);
        assertThat(DbSessionContext.from(new TestingAuthenticationToken("x", "y", "ROLE_WAGES_MAKER")))
                .as("non-JWT authentication").isEqualTo(DbSessionContext.ANONYMOUS);
        assertThat(DbSessionContext.from(auth(null, "SYSTEM_ADMIN")).placeScope()).isEqualTo(PlaceScope.NONE);
        assertThat(DbSessionContext.from(auth(null, "PLACE_MANAGER")).placeScope()).isEqualTo(PlaceScope.NONE);
        assertThat(DbSessionContext.from(auth(null, "offline_access", "MFA_REQUIRED")).placeScope())
                .as("unknown roles grant nothing").isEqualTo(PlaceScope.NONE);
    }

    @Test
    void rejectsMalformedPlaceClaims() {
        for (Object bad : List.of("abc", "-3", "1; DROP TABLE x", 0L, -1L, 1.5d, "")) {
            assertThat(DbSessionContext.from(auth(bad, "PLACE_MANAGER")).placeScope())
                    .as("place_id=%s", bad).isEqualTo(PlaceScope.NONE);
        }
    }
}
