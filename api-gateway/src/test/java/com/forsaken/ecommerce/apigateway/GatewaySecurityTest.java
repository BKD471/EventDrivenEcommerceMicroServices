package com.forsaken.ecommerce.apigateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.config.EnableWebFlux;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

@SpringJUnitConfig(GatewaySecurityTest.Config.class)
@ActiveProfiles("k8s")
class GatewaySecurityTest {
    @Autowired ApplicationContext context;
    WebTestClient client;
    @BeforeEach void setup() { client = WebTestClient.bindToApplicationContext(context).build(); }
    @Test void healthRemainsAvailableToKubelet() {
        client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    }
    @Test void apiRequiresToken() {
        client.get().uri("/api/v1/orders").exchange().expectStatus().isUnauthorized();
    }
    @Test void invalidTokenRejected() {
        client.get().uri("/api/v1/orders").headers(h -> h.setBearerAuth("invalid"))
                .exchange().expectStatus().isUnauthorized();
    }
    @Test void authenticatedRequestReachesApi() {
        client.get().uri("/api/v1/orders").headers(h -> h.setBearerAuth("valid"))
                .exchange().expectStatus().isOk();
    }
    @Configuration @EnableWebFlux @EnableWebFluxSecurity
    @Import(GatewaySecurityConfiguration.class)
    static class Config {
        @Bean ReactiveJwtDecoder decoder() {
            return token -> token.equals("valid")
                    ? Mono.just(Jwt.withTokenValue(token).header("alg", "RS256").subject("customer").build())
                    : Mono.error(new BadJwtException("invalid test token"));
        }
        @Bean RouterFunction<ServerResponse> routes() {
            return RouterFunctions.route().GET("/actuator/health/readiness", r -> ServerResponse.ok().build())
                    .GET("/api/v1/orders", r -> ServerResponse.ok().build()).build();
        }
    }
}
