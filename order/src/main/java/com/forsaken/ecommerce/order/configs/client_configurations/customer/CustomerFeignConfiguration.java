package com.forsaken.ecommerce.order.configs.client_configurations.customer;

import feign.Request;
import feign.RequestInterceptor;
import feign.auth.BasicAuthRequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.util.Assert;
import feign.codec.ErrorDecoder;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;

@RequiredArgsConstructor
public class CustomerFeignConfiguration {

    private final CustomerClientProperties props;

    // Feign-client scoped: never register this interceptor globally on unrelated clients.
    @Bean
    @Profile("k8s")
    public RequestInterceptor customerServiceAuthentication(@Value("${ORDER_SERVICE_PASSWORD}") String password) {
        Assert.hasText(password, "ORDER_SERVICE_PASSWORD must be configured");
        return new BasicAuthRequestInterceptor("order-service", password);
    }


    @Bean
    public Request.Options customerRequestOptions() {
        return new Request.Options(
                Math.toIntExact(props.connectTimeout().toMillis()),
                Math.toIntExact(props.readTimeout().toMillis())
        );
    }

    /**
     * Maps HTTP errors from Customer service
     * to domain-specific exceptions.
     */
    @Bean
    public ErrorDecoder customerErrorDecoder() {
        return new CustomerFeignErrorDecoder();
    }
}
