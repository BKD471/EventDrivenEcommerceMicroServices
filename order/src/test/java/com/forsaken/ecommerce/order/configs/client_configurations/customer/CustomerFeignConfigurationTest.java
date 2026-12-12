package com.forsaken.ecommerce.order.configs.client_configurations.customer;

import feign.RequestTemplate;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CustomerFeignConfigurationTest {
    @Test void internalLookupUsesServiceCredentials() {
        var configuration = new CustomerFeignConfiguration(new CustomerClientProperties(
                URI.create("http://customer-service:8090/api/v1/customers"), Duration.ofSeconds(1), Duration.ofSeconds(2)));
        RequestTemplate request = new RequestTemplate();
        request.uri("/id/alice");
        configuration.customerServiceAuthentication("test-password").apply(request);
        String expected = "Basic " + Base64.getEncoder().encodeToString(
                "order-service:test-password".getBytes(StandardCharsets.UTF_8));
        assertThat(request.headers().get("Authorization")).containsExactly(expected);
        assertThrows(IllegalArgumentException.class, () -> configuration.customerServiceAuthentication(" "));
    }
}
