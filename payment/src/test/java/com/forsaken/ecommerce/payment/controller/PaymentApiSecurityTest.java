package com.forsaken.ecommerce.payment.controller;

import com.forsaken.ecommerce.payment.configs.security.PaymentApiSecurityConfiguration;
import com.forsaken.ecommerce.payment.configs.security.ServiceSecurityConfiguration;
import com.forsaken.ecommerce.payment.service.IPaymentService;
import com.forsaken.ecommerce.payment.service.PaymentReportService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({PaymentControllerImpl.class, PaymentReportController.class})
@Import({ServiceSecurityConfiguration.class, PaymentApiSecurityConfiguration.class})
@ActiveProfiles("k8s")
@TestPropertySource(properties = {"ORDER_SERVICE_PASSWORD=test-secret", "batch.metadata.purge.enabled=false"})
class PaymentApiSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean IPaymentService payments;
    @MockBean PaymentReportService reports;
    @MockBean JwtDecoder decoder;
    @MockBean com.forsaken.ecommerce.common.batch.ClusterJobLock clusterJobLock;
    @MockBean org.springframework.data.jpa.mapping.JpaMetamodelMappingContext jpaMappingContext;

    @Test void anonymousAndInvalidBearerAreRejected() throws Exception {
        mvc.perform(get("/api/v1/payments/allPayments")).andExpect(status().isUnauthorized());
        when(decoder.decode("invalid")).thenThrow(new BadJwtException("invalid test token"));
        mvc.perform(get("/api/v1/payments/allPayments").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(payments);
    }

    @Test void onlyAdministratorCanReadFinancialListings() throws Exception {
        for (String path : new String[]{"/api/v1/payments/allPayments", "/api/v1/payments/summary"}) {
            mvc.perform(get(path).with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_orders:read"))))
                    .andExpect(status().isForbidden());
            mvc.perform(get(path).with(httpBasic("order-service", "test-secret")))
                    .andExpect(status().isForbidden());
            mvc.perform(get(path).with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                    .andExpect(status().isCreated());
        }
        mvc.perform(get("/api/v1/payments/reports/daily").param("from", "2026-01-01").param("to", "2026-01-02")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isOk());
        verify(reports).findDailySummaries(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2));
    }

    @Test void internalTransitionsRequireServiceCredentialsAndCsrf() throws Exception {
        mvc.perform(post("/api/v1/payments/42/confirm")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/payments/42/confirm")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/payments/42/confirm").with(httpBasic("order-service", "wrong"))
                        .header("X-CSRF-TOKEN", "test-secret"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/payments/42/confirm").with(httpBasic("order-service", "test-secret")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(payments);
        mvc.perform(post("/api/v1/payments/42/confirm").with(httpBasic("order-service", "test-secret"))
                        .header("X-CSRF-TOKEN", "test-secret"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/payments/42/cancel").with(httpBasic("order-service", "test-secret"))
                        .header("X-CSRF-TOKEN", "test-secret"))
                .andExpect(status().isOk());
        verify(payments).confirmPayment(42);
        verify(payments).cancelPayment(42);
    }

    @Test void paymentCreationRemainsAvailableOnlyToOrderService() throws Exception {
        String body = """
                {"amount":10,"paymentMethod":"PAYPAL","orderId":42,"orderReference":"order-42",
                 "customer":{"id":"customer-1","firstname":"Test","lastname":"User","email":"test@example.com"}}
                """;
        mvc.perform(post("/api/v1/payments").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(body).with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/payments").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(body).with(httpBasic("order-service", "test-secret")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(payments);
        mvc.perform(post("/api/v1/payments").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(body).with(httpBasic("order-service", "test-secret"))
                        .header("X-CSRF-TOKEN", "test-secret"))
                .andExpect(status().isCreated());
        verify(payments).createPayment(any());
    }

    @Test void statusAndReconciliationAreInternalOnly() throws Exception {
        mvc.perform(get("/api/v1/payments/42/status").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/payments/42/status").with(httpBasic("order-service", "test-secret")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/payments/reconciliation").param("status", "AUTHORIZED")
                        .param("olderThan", "2026-01-01T00:00:00").with(httpBasic("order-service", "test-secret")))
                .andExpect(status().isOk());
        verify(payments).findStatusByOrderId(42);
    }

    @Test void unknownRoutesAndMethodsAreDeniedEvenToAdmin() throws Exception {
        for (String path : new String[]{"/api/v1/payments/unknown", "/api/v1/payments/reports/unknown", "/actuator/env"}) {
            mvc.perform(get(path).with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(delete("/api/v1/payments/42").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/logout").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(payments, reports);
    }
}
