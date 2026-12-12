package com.forsaken.ecommerce.common.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.jwt.JwtException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApiJwtConfigurationTest {
    @Test void validatesSignedTokensAndRequiredClaims() throws Exception {
        RSAKey trusted = new RSAKeyGenerator(2048).keyID("test").generate();
        RSAKey untrusted = new RSAKeyGenerator(2048).keyID("test").generate();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            String body = exchange.getRequestURI().getPath().equals("/jwks")
                    ? new JWKSet(trusted.toPublicJWK()).toString()
                    : "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + issuer + "/jwks\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var decoder = new ApiJwtConfiguration().apiJwtDecoder(issuer, "ecommerce-api");
            assertThat(decoder.decode(token(trusted, issuer, b -> {})).getSubject()).isEqualTo("user");
            for (Consumer<JWTClaimsSet.Builder> invalid : java.util.List.<Consumer<JWTClaimsSet.Builder>>of(
                    b -> b.issuer("https://different.invalid"),
                    b -> b.audience("different-api"),
                    b -> b.claim("aud", null),
                    b -> b.expirationTime(Date.from(Instant.now().minusSeconds(120))),
                    b -> b.claim("exp", null),
                    b -> b.claim("sub", null),
                    b -> b.subject(" "),
                    b -> b.notBeforeTime(Date.from(Instant.now().plusSeconds(120))))) {
                String encoded = token(trusted, issuer, invalid);
                assertThrows(JwtException.class, () -> decoder.decode(encoded));
            }
            String forged = token(untrusted, issuer, b -> {});
            assertThrows(JwtException.class, () -> decoder.decode(forged));
        } finally {
            server.stop(0);
        }
    }

    @Test void nonWebWorkersDoNotInitializeOidc() {
        new ApplicationContextRunner().withUserConfiguration(ApiJwtConfiguration.class)
                .withPropertyValues("spring.profiles.active=k8s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("apiJwtDecoder");
                });
    }

    private String token(RSAKey key, String issuer, Consumer<JWTClaimsSet.Builder> change) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer(issuer).audience("ecommerce-api")
                .subject("user").expirationTime(Date.from(Instant.now().plusSeconds(120)));
        change.accept(claims);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }
}
