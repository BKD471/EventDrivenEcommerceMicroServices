package com.forsaken.ecommerce.apigateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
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

import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

@SpringJUnitConfig(GatewaySecurityTest.Config.class)
@ActiveProfiles("k8s")
class GatewaySecurityTest {
    @Autowired ApplicationContext context;
    @Autowired AtomicInteger upstreamCalls;
    WebTestClient client;

    @BeforeEach void setup() {
        client = WebTestClient.bindToApplicationContext(context).build();
        upstreamCalls.set(0);
    }

    @Test void healthRemainsAvailableToKubelet() {
        client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    }

    @Test void apiRequiresToken() {
        client.get().uri("/api/v1/products").exchange().expectStatus().isUnauthorized();
        assertThat(upstreamCalls.get()).isZero();
    }

    @Test void invalidTokenRejected() {
        client.get().uri("/api/v1/products").headers(h -> h.setBearerAuth("invalid"))
                .exchange().expectStatus().isUnauthorized();
        assertThat(upstreamCalls.get()).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "GET,/api/v1/products,catalog:read",
        "GET,/api/v1/products/42,catalog:read",
        "GET,/api/v1/products/findAll,catalog:read",
        "GET,/api/v1/products/category/2,catalog:read",
        "GET,/api/v1/customers/id/customer-a,customers:read",
        "GET,/api/v1/customers/exists/customer-a,customers:read",
        "PUT,/api/v1/customers,customers:write",
        "POST,/api/v1/orders,orders:write",
        "GET,/api/v1/orders/id/42,orders:read",
        "GET,/api/v1/orders/customer/customer-a,orders:read",
        "GET,/api/v1/order-lines/order/reference-a,orders:read",
        "GET,/api/v1/products,ecommerce:admin"
    })
    void scopedPublicOperationsReachUpstream(String method, String path, String scope) {
        client.method(HttpMethod.valueOf(method)).uri(path).headers(h -> h.setBearerAuth(scope.replace(':', '.')))
                .exchange().expectStatus().isOk();
        assertThat(upstreamCalls.get()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"authenticated-only", "customers:read", "catalog:read-extra"})
    void tokenNeedsExactOperationScope(String scope) {
        client.get().uri("/api/v1/products").headers(h -> h.setBearerAuth(scope.replace(':', '.')))
                .exchange().expectStatus().isForbidden();
        assertThat(upstreamCalls.get()).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "POST,/api/v1/products/create", "POST,/api/v1/products/purchase",
        "POST,/api/v1/products/reservations", "POST,/api/v1/products/reservations/ref/release",
        "GET,/api/v1/products/reservations/reconciliation", "GET,/api/v1/products/presigned-url",
        "GET,/api/v1/products/download-url", "GET,/api/v1/products/unknown",
        "GET,/api/v1/products/42/extra", "DELETE,/api/v1/products/42",
        "POST,/api/v1/customers/create", "GET,/api/v1/customers",
        "GET,/api/v1/customers/email/person@example.com", "DELETE,/api/v1/customers/customer-a",
        "GET,/api/v1/orders", "GET,/api/v1/orders/reference/ref/saga-status",
        "GET,/api/v1/orders/reports/daily", "POST,/api/v1/payments",
        "POST,/api/v1/payments/42/confirm", "GET,/api/v1/payments/allPayments",
        "GET,/api/v1/payments/42/status", "GET,/api/v1/payments/reconciliation",
        "GET,/actuator/env", "GET,/api/v2/products", "POST,/logout", "POST,/actuator/health/readiness"
    })
    void internalAndUnknownOperationsNeverReachUpstreamEvenForAdmin(String method, String path) {
        client.method(HttpMethod.valueOf(method)).uri(path)
                .headers(h -> h.setBearerAuth("ecommerce.admin"))
                .exchange().expectStatus().isForbidden();
        assertThat(upstreamCalls.get()).isZero();
    }

    @Test void internalBasicCredentialsCannotEnterThroughGateway() {
        client.post().uri("/api/v1/products/reservations")
                .headers(h -> h.setBasicAuth("order-service", "irrelevant"))
                .exchange().expectStatus().isUnauthorized();
        assertThat(upstreamCalls.get()).isZero();
    }

    @Configuration @EnableWebFlux @EnableWebFluxSecurity
    @Import(GatewaySecurityConfiguration.class)
    static class Config {
        @Bean ReactiveJwtDecoder decoder() {
            return token -> token.equals("invalid")
                    ? Mono.error(new BadJwtException("invalid test token"))
                    : Mono.just(Jwt.withTokenValue(token).header("alg", "RS256")
                            .subject("customer").claim("scope", token.replace('.', ':')).build());
        }
        @Bean AtomicInteger upstreamCalls() { return new AtomicInteger(); }
        @Bean RouterFunction<ServerResponse> routes(AtomicInteger calls) {
            // Catch-all backend makes denial assertions independent of missing controllers/404s.
            return RouterFunctions.route(r -> true, r -> {
                calls.incrementAndGet();
                return ServerResponse.ok().build();
            });
        }
    }
}
