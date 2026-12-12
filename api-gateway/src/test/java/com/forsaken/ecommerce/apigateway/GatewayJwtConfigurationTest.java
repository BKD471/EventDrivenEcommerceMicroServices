package com.forsaken.ecommerce.apigateway;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import static org.junit.jupiter.api.Assertions.*;

class GatewayJwtConfigurationTest {
    @Test void signedTokensMustMatchIdentityAndLifetimeContract() throws Exception {
        var key = new RSAKeyGenerator(2048).keyID("test").generate();
        var otherKey = new RSAKeyGenerator(2048).keyID("test").generate();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            String body = exchange.getRequestURI().getPath().equals("/jwks")
                    ? new JWKSet(key.toPublicJWK()).toString()
                    : "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + issuer + "/jwks\"}";
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        server.start();
        try {
            var decoder = new GatewayJwtConfiguration().jwtDecoder(issuer, "ecommerce-api");
            for (String scenario : new String[]{"valid", "wrong-audience", "missing-audience",
                    "wrong-issuer", "expired", "not-yet-valid", "missing-expiry", "missing-subject",
                    "wrong-signature"}) {
                var claims = new JWTClaimsSet.Builder().issuer(issuer).subject("customer")
                        .audience("ecommerce-api")
                        .expirationTime(Date.from(Instant.now().plusSeconds(300)));
                switch (scenario) {
                    case "wrong-audience" -> claims.audience("another-api");
                    case "missing-audience" -> claims.claim("aud", null);
                    case "wrong-issuer" -> claims.issuer("https://untrusted.example.invalid");
                    case "expired" -> claims.expirationTime(Date.from(Instant.now().minusSeconds(300)));
                    case "not-yet-valid" -> claims.notBeforeTime(Date.from(Instant.now().plusSeconds(240)));
                    case "missing-expiry" -> claims.expirationTime(null);
                    case "missing-subject" -> claims.subject(null);
                }
                var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims.build());
                token.sign(new RSASSASigner(scenario.equals("wrong-signature") ? otherKey : key));
                if (scenario.equals("valid")) {
                    assertEquals("customer", decoder.decode(token.serialize()).block().getSubject());
                } else {
                    assertThrows(RuntimeException.class, () -> decoder.decode(token.serialize()).block(), scenario);
                }
            }
        } finally { server.stop(0); }
    }
}
