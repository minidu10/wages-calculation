package com.wages.payroll.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class KeycloakRealmRoleConverterTest {

    private final KeycloakRealmRoleConverter converter = new KeycloakRealmRoleConverter();

    private static Jwt jwt(Map<String, Object> claims) {
        Jwt.Builder b = Jwt.withTokenValue("t").header("alg", "RS256").subject("s")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        claims.forEach(b::claim);
        return b.build();
    }

    @Test
    void mapsKnownRealmRolesOnly() {
        Jwt token = jwt(Map.of("realm_access", Map.of("roles",
                List.of("WAGES_MAKER", "MFA_REQUIRED", "offline_access", "default-roles-payroll", "ROLE_SYSTEM_ADMIN"))));
        assertThat(converter.convert(token)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_WAGES_MAKER");
    }

    @Test
    void missingOrMalformedClaimYieldsNoAuthorities() {
        assertThat(converter.convert(jwt(Map.of("scope", "openid")))).isEmpty();
        assertThat(converter.convert(jwt(Map.of("realm_access", "WAGES_MAKER")))).isEmpty();
        assertThat(converter.convert(jwt(Map.of("realm_access", Map.of("roles", "WAGES_MAKER"))))).isEmpty();
    }

    @Test
    void ignoresClientRolesAndScopes() {
        Jwt token = jwt(Map.of(
                "scope", "WAGES_MAKER FINANCE_APPROVER",
                "resource_access", Map.of("payroll-web", Map.of("roles", List.of("FINANCE_APPROVER")))));
        assertThat(converter.convert(token)).isEmpty();
    }
}
