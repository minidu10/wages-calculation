package com.wages.payroll.support;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import com.wages.payroll.security.Role;
import com.wages.payroll.security.SecurityConfig;

/**
 * Boots the full application against a real PostgreSQL 19 container initialised with the SAME
 * role/database script docker-compose uses, so Flyway runs as {@code payroll_owner} and the
 * app connects as the RLS-restricted {@code payroll_app}. One container + one Spring context
 * are shared by every integration test class.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    protected static final String OWNER_USER = "payroll_owner";
    protected static final String APP_USER = "payroll_app";
    private static final String OWNER_PASSWORD = "owner-" + UUID.randomUUID();
    private static final String APP_PASSWORD = "app-" + UUID.randomUUID();
    private static final String FIELD_KEY = randomKey();
    private static final String BLIND_INDEX_KEY = randomKey();

    private static String randomKey() {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        return java.util.Base64.getEncoder().encodeToString(key);
    }

    private static final Path INIT_SCRIPT = Path.of("..", "infra", "postgres", "init", "01-roles-and-databases.sh");

    protected static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:19-alpine"))
                    .withEnv("PAYROLL_OWNER_DB_USER", OWNER_USER)
                    .withEnv("PAYROLL_OWNER_DB_PASSWORD", OWNER_PASSWORD)
                    .withEnv("PAYROLL_APP_DB_USER", APP_USER)
                    .withEnv("PAYROLL_APP_DB_PASSWORD", APP_PASSWORD)
                    .withCopyFileToContainer(MountableFile.forHostPath(INIT_SCRIPT, 0755),
                            "/docker-entrypoint-initdb.d/01-roles-and-databases.sh");

    protected static final TestJwtIssuer JWT = TestJwtIssuer.start();

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", AbstractIntegrationTest::jdbcUrl);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", () -> OWNER_USER);
        registry.add("spring.flyway.password", () -> OWNER_PASSWORD);
        registry.add("spring.flyway.placeholders.app_role", () -> APP_USER);
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> TestJwtIssuer.ISSUER);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", JWT::jwkSetUri);
        registry.add("payroll.crypto.field-key", () -> FIELD_KEY);
        registry.add("payroll.crypto.blind-index-key", () -> BLIND_INDEX_KEY);
    }

    protected static String jdbcUrl() {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432)
                + "/payroll?currentSchema=payroll";
    }

    /** Schema owner connection: bypasses RLS (owner) — used for fixtures and tamper tests. */
    protected static JdbcTemplate ownerJdbc() {
        return new JdbcTemplate(new DriverManagerDataSource(jdbcUrl(), OWNER_USER, OWNER_PASSWORD));
    }

    /** The application's RLS-wrapped runtime DataSource ({@code payroll_app}). */
    @Autowired
    protected DataSource dataSource;

    @Autowired
    protected MockMvc mockMvc;

    protected JdbcTemplate appJdbc() {
        return new JdbcTemplate(dataSource);
    }

    /** Puts a Keycloak-shaped authentication on this thread, as the JWT filter would. */
    protected static void authenticateAs(String username, Long placeId, Role... roles) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject(UUID.randomUUID().toString())
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", List.of(roles).stream().map(Enum::name).toList()))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        if (placeId != null) {
            jwt.claim("place_id", placeId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                SecurityConfig.keycloakJwtAuthenticationConverter().convert(jwt.build()));
    }

    protected static void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }
}
