package com.forsaken.ecommerce.customer.controller;

import com.forsaken.ecommerce.customer.configs.security.CustomerSecurityConfiguration;
import com.forsaken.ecommerce.customer.service.ICustomerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = CustomerControllerImpl.class, properties = {
        "ORDER_SERVICE_PASSWORD=internal-test-password", "spring.cloud.config.enabled=false"})
@Import(CustomerSecurityConfiguration.class)
@ActiveProfiles("k8s")
class CustomerApiSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean ICustomerService service;
    @MockBean JwtDecoder decoder;

    @Test void readRequiresAuthenticationScopeAndMatchingCustomer() throws Exception {
        mvc.perform(get("/api/v1/customers/id/alice")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/customers/id/alice").with(token("alice", "orders:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/customers/id/alice").with(token("bob", "customers:read")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
        mvc.perform(get("/api/v1/customers/id/alice").with(token("alice", "customers:read")))
                .andExpect(status().isOk());
        verify(service).findById("alice");
    }

    @Test void missingOrMalformedCustomerClaimFailsClosed() throws Exception {
        for (Object claim : new Object[]{"", " ", 123, java.util.List.of("alice")}) {
            mvc.perform(get("/api/v1/customers/id/alice").with(token(claim, "customers:read")))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/customers/id/alice").with(jwt()
                .authorities(new SimpleGrantedAuthority("SCOPE_customers:read"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test void updateUsesBodyOwnershipBeforeMutation() throws Exception {
        String body = """
                {"id":"alice","firstname":"Alice","lastname":"Test","email":"alice@example.test","address":{}}
                """;
        mvc.perform(put("/api/v1/customers").contentType("application/json").content(body)
                .with(token("bob", "customers:write"))).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/customers").contentType("application/json").content(body.replace("\"alice\",", "null,"))
                .with(token("alice", "customers:write"))).andExpect(status().isForbidden());
        verifyNoInteractions(service);
        mvc.perform(put("/api/v1/customers").contentType("application/json").content(body)
                .with(token("alice", "customers:write"))).andExpect(status().isAccepted());
        verify(service).updateCustomer(any());
    }

    @Test void internalCredentialCanOnlyReadCustomerById() throws Exception {
        mvc.perform(get("/api/v1/customers/id/alice").with(httpBasic("order-service", "internal-test-password")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customers/id/alice").with(httpBasic("order-service", "wrong-password")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/customers").with(httpBasic("order-service", "internal-test-password")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/customers/alice").with(httpBasic("order-service", "internal-test-password")))
                .andExpect(status().isForbidden());
        verify(service).findById("alice");
        verifyNoMoreInteractions(service);
    }

    @Test void unknownRoutesAndLogoutFailClosed() throws Exception {
        mvc.perform(post("/logout").with(token("operator", "ecommerce:admin")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/unknown").with(token("operator", "ecommerce:admin")))
                .andExpect(status().isForbidden());
    }

    @Test void administrativeEndpointsRequireAdminAuthority() throws Exception {
        mvc.perform(get("/api/v1/customers").with(token("alice", "customers:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/customers/email/alice@example.test").with(token("alice", "customers:read")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/customers/alice").with(token("alice", "customers:write")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
        mvc.perform(get("/api/v1/customers").with(token("operator", "ecommerce:admin")))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/customers/alice").with(token("operator", "ecommerce:admin")))
                .andExpect(status().isOk());
    }

    private RequestPostProcessor token(Object customer, String scope) {
        return jwt().jwt(jwt -> jwt.claim("customer_id", customer))
                .authorities(new SimpleGrantedAuthority("SCOPE_" + scope));
    }
}
