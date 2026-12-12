package com.forsaken.ecommerce.apigateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;

/** Explicit public API surface. Service credentials and administrative APIs stay internal. */
@Configuration
public class GatewaySecurityConfiguration {
    @Bean
    @Profile("k8s")
    SecurityWebFilterChain kubernetesSecurity(ServerHttpSecurity http) {
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .authorizeExchange(authorize -> authorize
                        .pathMatchers(HttpMethod.GET, "/actuator/health/**", "/actuator/prometheus", "/actuator/info").permitAll()
                        .pathMatchers(HttpMethod.GET,
                                "/api/v1/products", "/api/v1/products/findAll",
                                "/api/v1/products/{id:[0-9]+}",
                                "/api/v1/products/category/{id:[0-9]+}")
                        .hasAnyAuthority("SCOPE_catalog:read", "SCOPE_ecommerce:admin")
                        .pathMatchers(HttpMethod.GET,
                                "/api/v1/customers/id/*", "/api/v1/customers/exists/*")
                        .hasAnyAuthority("SCOPE_customers:read", "SCOPE_ecommerce:admin")
                        .pathMatchers(HttpMethod.PUT, "/api/v1/customers")
                        .hasAnyAuthority("SCOPE_customers:write", "SCOPE_ecommerce:admin")
                        .pathMatchers(HttpMethod.POST, "/api/v1/orders")
                        .hasAnyAuthority("SCOPE_orders:write", "SCOPE_ecommerce:admin")
                        .pathMatchers(HttpMethod.GET,
                                "/api/v1/orders/id/{id:[0-9]+}",
                                "/api/v1/orders/customer/*", "/api/v1/order-lines/order/*")
                        .hasAnyAuthority("SCOPE_orders:read", "SCOPE_ecommerce:admin")
                        .anyExchange().denyAll())
                .oauth2ResourceServer(resource -> resource.jwt(Customizer.withDefaults()))
                .build();
    }

    @Bean
    @Profile("!k8s")
    SecurityWebFilterChain localDevelopmentSecurity(ServerHttpSecurity http) {
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(authorize -> authorize.anyExchange().permitAll()).build();
    }
}
