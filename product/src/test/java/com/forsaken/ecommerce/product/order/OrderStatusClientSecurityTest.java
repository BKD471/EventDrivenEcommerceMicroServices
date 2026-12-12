package com.forsaken.ecommerce.product.order;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.client.MockServerRestTemplateCustomizer;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OrderStatusClientSecurityTest {
    private final ReservationOrderClientProperties properties = new ReservationOrderClientProperties(
            URI.create("http://order-service:8070/api/v1/orders"), Duration.ofSeconds(1), Duration.ofSeconds(1));

    @Test void kubernetesLookupSendsServiceCredential() {
        var customizer = new MockServerRestTemplateCustomizer();
        var environment = new MockEnvironment().withProperty("ORDER_SERVICE_PASSWORD", "test-secret");
        environment.setActiveProfiles("k8s");
        var client = new OrderStatusClientImpl(new RestTemplateBuilder(customizer), properties, environment);
        var server = customizer.getServer();
        server.expect(requestTo("http://order-service:8070/api/v1/orders/reference/order-42/saga-status"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder()
                        .encodeToString("order-service:test-secret".getBytes(StandardCharsets.UTF_8))))
                .andRespond(withSuccess("{\"status\":\"SUCCESS\",\"data\":\"COMPLETED\"}", MediaType.APPLICATION_JSON));
        assertThat(client.findSagaStatus("order-42")).contains("COMPLETED");
        server.verify();
    }

    @Test void localLookupDoesNotRequireOrSendServiceCredential() {
        var customizer = new MockServerRestTemplateCustomizer();
        var client = new OrderStatusClientImpl(new RestTemplateBuilder(customizer), properties, new MockEnvironment());
        var server = customizer.getServer();
        server.expect(requestTo("http://order-service:8070/api/v1/orders/reference/order-42/saga-status"))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andRespond(withSuccess("{\"status\":\"SUCCESS\",\"data\":null}", MediaType.APPLICATION_JSON));
        assertThat(client.findSagaStatus("order-42")).isEmpty();
        server.verify();
    }

    @Test void kubernetesLookupFailsClosedWithoutCredential() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("k8s");
        assertThatThrownBy(() -> new OrderStatusClientImpl(new RestTemplateBuilder(), properties, environment))
                .isInstanceOf(IllegalStateException.class);
    }
}
