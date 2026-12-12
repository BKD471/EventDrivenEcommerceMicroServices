package com.forsaken.ecommerce.payment.configs.security;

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

/** Payment mutations/status are internal; financial listings are operator-only. */
@Configuration
@Profile("k8s")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Import(ApiJwtConfiguration.class)
public class PaymentApiSecurityConfiguration {
    @Bean
    SecurityFilterChain paymentApiSecurity(HttpSecurity http, CsrfTokenRepository csrfTokenRepository)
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
                        .requestMatchers(HttpMethod.POST, "/api/v1/payments").hasRole("ORDER_SERVICE")
                        .requestMatchers(new RegexRequestMatcher("/api/v1/payments/[0-9]+/(?:confirm|cancel)(?:\\?.*)?", "POST"))
                                .hasRole("ORDER_SERVICE")
                        .requestMatchers(new RegexRequestMatcher("/api/v1/payments/[0-9]+/status(?:\\?.*)?", "GET"))
                                .hasRole("ORDER_SERVICE")
                        .requestMatchers(HttpMethod.GET, "/api/v1/payments/reconciliation").hasRole("ORDER_SERVICE")
                        .requestMatchers(HttpMethod.GET, "/api/v1/payments/summary", "/api/v1/payments/allPayments",
                                "/api/v1/payments/reports/daily").hasAuthority("SCOPE_ecommerce:admin")
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults())
                .oauth2ResourceServer(resource -> resource.jwt(Customizer.withDefaults()))
                .build();
    }
}
