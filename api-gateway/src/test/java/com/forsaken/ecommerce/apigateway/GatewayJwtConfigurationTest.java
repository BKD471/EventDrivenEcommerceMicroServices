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
    @Test void signedTokenAcceptedAndWrongAudienceRejected() throws Exception {
        var key = new RSAKeyGenerator(2048).keyID("test").generate();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            String body = exchange.getRequestURI().getPath().equals("/jwks")
                    ? new JWKSet(key.toPublicJWK()).toString()
                    : "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + issuer + "/jwks\"}";
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, data.length); exchange.getResponseBody().write(data); exchange.close();
        });
        server.start();
        try {
            var decoder = new GatewayJwtConfiguration().jwtDecoder(issuer, "ecommerce-api");
            for (String audience : new String[]{"ecommerce-api", "another-api"}) {
                var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(),
                        new JWTClaimsSet.Builder().issuer(issuer).subject("customer").audience(audience)
                                .expirationTime(Date.from(Instant.now().plusSeconds(60))).build());
                token.sign(new RSASSASigner(key));
                if (audience.equals("ecommerce-api")) assertEquals("customer", decoder.decode(token.serialize()).block().getSubject());
                else assertThrows(RuntimeException.class, () -> decoder.decode(token.serialize()).block());
            }
        } finally { server.stop(0); }
    }
}
