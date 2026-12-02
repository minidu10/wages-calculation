package com.wages.payroll.support;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

/**
 * Stands in for Keycloak in tests: serves a JWKS endpoint and mints RS256 tokens shaped like
 * Keycloak's (realm_access.roles, preferred_username, place_id, aud=payroll-api), so the real
 * Spring Security decoder validates signature, issuer, audience and expiry.
 */
public final class TestJwtIssuer {

    public static final String ISSUER = "http://test-keycloak/realms/payroll";
    public static final String AUDIENCE = "payroll-api";

    private final RSAKey signingKey;
    private final RSAKey foreignKey; // same kid, different key material: forged signature
    private final HttpServer server;

    private TestJwtIssuer() {
        try {
            String kid = "test-" + UUID.randomUUID();
            signingKey = new RSAKeyGenerator(2048).keyID(kid).generate();
            foreignKey = new RSAKeyGenerator(2048).keyID(kid).generate();
            byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/certs", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, jwks.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(jwks);
                }
            });
            server.start();
        } catch (JOSEException | IOException e) {
            throw new IllegalStateException("cannot start test JWT issuer", e);
        }
    }

    public static TestJwtIssuer start() {
        return new TestJwtIssuer();
    }

    public String jwkSetUri() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/certs";
    }

    public TokenBuilder token(String username) {
        return new TokenBuilder(username);
    }

    public final class TokenBuilder {
        private final JWTClaimsSet.Builder claims;
        private boolean forged;

        private TokenBuilder(String username) {
            Instant now = Instant.now();
            claims = new JWTClaimsSet.Builder()
                    .issuer(ISSUER)
                    .audience(AUDIENCE)
                    .subject(UUID.randomUUID().toString())
                    .claim("preferred_username", username)
                    .claim("azp", "payroll-web")
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(now.plusSeconds(300)));
        }

        public TokenBuilder roles(String... roles) {
            claims.claim("realm_access", Map.of("roles", List.of(roles)));
            return this;
        }

        public TokenBuilder placeId(long placeId) {
            claims.claim("place_id", placeId);
            return this;
        }

        public TokenBuilder issuer(String issuer) {
            claims.issuer(issuer);
            return this;
        }

        public TokenBuilder audience(String audience) {
            claims.audience(audience);
            return this;
        }

        public TokenBuilder expiredSecondsAgo(long seconds) {
            Instant now = Instant.now();
            claims.issueTime(Date.from(now.minusSeconds(seconds + 600)))
                    .expirationTime(Date.from(now.minusSeconds(seconds)));
            return this;
        }

        public TokenBuilder forgedSignature() {
            forged = true;
            return this;
        }

        public String build() {
            try {
                RSAKey key = forged ? foreignKey : signingKey;
                SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID(key.getKeyID()).type(JOSEObjectType.JWT).build(), claims.build());
                jwt.sign(new RSASSASigner(key));
                return jwt.serialize();
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }

        public String bearer() {
            return "Bearer " + build();
        }
    }
}
