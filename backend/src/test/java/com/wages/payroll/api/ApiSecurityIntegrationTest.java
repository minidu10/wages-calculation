package com.wages.payroll.api;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import com.wages.payroll.support.AbstractIntegrationTest;

/**
 * Full filter chain with real RS256 tokens served from a JWKS endpoint: signature, issuer,
 * audience and expiry are validated by Spring Security exactly as in production.
 */
class ApiSecurityIntegrationTest extends AbstractIntegrationTest {

    @Test
    void healthIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void apiRequiresABearerToken() throws Exception {
        mockMvc.perform(get("/api/v1/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void placeManagerTokenMapsToPlaceScopedDatabaseSession() throws Exception {
        String token = JWT.token("pm.place7").roles("PLACE_MANAGER", "offline_access", "MFA_REQUIRED").placeId(7).bearer();

        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("pm.place7"))
                .andExpect(jsonPath("$.roles").value(containsInAnyOrder("PLACE_MANAGER")))
                .andExpect(jsonPath("$.placeScope").value("PLACE"))
                .andExpect(jsonPath("$.placeId").value(7))
                // read back from PostgreSQL: the JWT reached the DB session
                .andExpect(jsonPath("$.dbSession.placeScope").value("PLACE"))
                .andExpect(jsonPath("$.dbSession.placeId").value("7"))
                .andExpect(jsonPath("$.dbSession.appUser").value("pm.place7"))
                .andExpect(jsonPath("$.dbSession.dbRole").value(APP_USER));
    }

    @Test
    void headOfficeTokenMapsToAllPlaces() throws Exception {
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION,
                        JWT.token("wages.dev").roles("WAGES_MAKER", "MFA_REQUIRED").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.placeScope").value("ALL"))
                .andExpect(jsonPath("$.dbSession.placeScope").value("ALL"));
    }

    @Test
    void invalidTokensAreRejected() throws Exception {
        String[] bad = {
                JWT.token("x").roles("WAGES_MAKER").audience("some-other-api").bearer(),
                JWT.token("x").roles("WAGES_MAKER").issuer("http://evil/realms/payroll").bearer(),
                JWT.token("x").roles("WAGES_MAKER").expiredSecondsAgo(120).bearer(),
                JWT.token("x").roles("WAGES_MAKER").forgedSignature().bearer(),
                "Bearer not-a-jwt",
        };
        for (String token : bad) {
            mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void auditVerificationIsRoleGuarded() throws Exception {
        for (String role : new String[]{"PLACE_MANAGER", "TRANSPORT_MANAGER", "MAIN_HR", "WAGES_MAKER"}) {
            mockMvc.perform(get("/api/v1/audit/chain-verification")
                            .header(HttpHeaders.AUTHORIZATION, JWT.token("u").roles(role).placeId(1).bearer()))
                    .andExpect(status().isForbidden());
        }
        for (String role : new String[]{"SYSTEM_ADMIN", "FINANCE_APPROVER"}) {
            mockMvc.perform(get("/api/v1/audit/chain-verification")
                            .header(HttpHeaders.AUTHORIZATION, JWT.token("u").roles(role).bearer()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.valid").value(true));
        }
    }

    @Test
    void unmappedPathsAreDenied() throws Exception {
        mockMvc.perform(get("/internal/anything")
                        .header(HttpHeaders.AUTHORIZATION, JWT.token("u").roles("SYSTEM_ADMIN").bearer()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/env")
                        .header(HttpHeaders.AUTHORIZATION, JWT.token("u").roles("SYSTEM_ADMIN").bearer()))
                .andExpect(status().isForbidden());
    }
}
