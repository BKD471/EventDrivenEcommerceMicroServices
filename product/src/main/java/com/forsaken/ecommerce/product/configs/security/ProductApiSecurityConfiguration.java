package com.forsaken.ecommerce.product.configs.security;

import com.forsaken.ecommerce.common.security.ApiJwtConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;

/** Public catalog, operator actions and internal commands have separate authorities. */
@Configuration
@Profile("k8s")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Import(ApiJwtConfiguration.class)
public class ProductApiSecurityConfiguration {
    @Bean
    SecurityFilterChain productApiSecurity(HttpSecurity http, CsrfTokenRepository csrfTokenRepository)
            throws Exception {
        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(request -> {
                            String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
                            return !java.util.Set.of("GET", "HEAD", "OPTIONS", "TRACE").contains(request.getMethod())
                                    && authorization != null
                                    && authorization.regionMatches(true, 0, "Basic ", 0, 6);
                        }))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**",
                                "/actuator/prometheus", "/actuator/info").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/products/purchase", "/api/v1/products/reservations",
                                "/api/v1/products/reservations/*/release").hasRole("ORDER_SERVICE")
                        .requestMatchers(HttpMethod.GET, "/api/v1/products/reservations/*/reconciliation",
                                "/api/v1/products/reservations/reconciliation").hasRole("ORDER_SERVICE")
                        .requestMatchers(HttpMethod.POST, "/api/v1/products/create").hasAuthority("SCOPE_ecommerce:admin")
                        .requestMatchers(HttpMethod.GET, "/api/v1/products/presigned-url", "/api/v1/products/download-url")
                                .hasAuthority("SCOPE_ecommerce:admin")
                        .requestMatchers(HttpMethod.GET, "/api/v1/products", "/api/v1/products/findAll")
                                .hasAnyAuthority("SCOPE_catalog:read", "SCOPE_ecommerce:admin")
                        .requestMatchers(new RegexRequestMatcher("/api/v1/products/(?:[0-9]+|category/[0-9]+)(?:\\?.*)?", "GET"))
                                .hasAnyAuthority("SCOPE_catalog:read", "SCOPE_ecommerce:admin")
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults())
                .oauth2ResourceServer(resource -> resource.jwt(Customizer.withDefaults()))
                .build();
    }
}
