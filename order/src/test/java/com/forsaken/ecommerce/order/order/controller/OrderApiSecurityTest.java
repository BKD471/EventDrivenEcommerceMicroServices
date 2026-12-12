package com.forsaken.ecommerce.order.order.controller;

import com.forsaken.ecommerce.order.configs.security.OrderSecurityConfiguration;
import com.forsaken.ecommerce.order.configs.security.OrderOwnership;
import com.forsaken.ecommerce.order.order.dto.OrderResponse;
import com.forsaken.ecommerce.order.order.repository.IOrderRepository;
import com.forsaken.ecommerce.order.order.service.IOrderService;
import com.forsaken.ecommerce.order.order.service.OrderReportService;
import com.forsaken.ecommerce.order.orderline.controller.OrderLineControllerImpl;
import com.forsaken.ecommerce.order.orderline.service.IOrderLineService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.interceptor.CacheInterceptor;
import org.springframework.cache.interceptor.CacheableOperation;
import org.springframework.cache.interceptor.NameMatchCacheOperationSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(properties = {"ORDER_SERVICE_PASSWORD=internal-test-password", "spring.cloud.config.enabled=false"})
@ContextConfiguration(classes = {OrderControllerImpl.class, OrderLineControllerImpl.class,
        OrderReportController.class, OrderSecurityConfiguration.class, OrderOwnership.class,
        OrderApiSecurityTest.CachedService.class})
@ActiveProfiles("k8s")
class OrderApiSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired @Qualifier("rawOrders") IOrderService service;
    @Autowired ConcurrentMapCacheManager cache;
    @MockBean IOrderRepository repository;
    @MockBean IOrderLineService lines;
    @MockBean OrderReportService reports;
    @MockBean JwtDecoder decoder;

    @BeforeEach void resetService() {
        reset(service);
        cache.getCache("orderById").clear();
    }

    @Test void warmedCacheDoesNotGrantAnotherCustomerAccess() throws Exception {
        when(repository.existsByIdAndCustomerId(7, "alice")).thenReturn(true);
        when(service.findById(7)).thenReturn(OrderResponse.builder().id(7).customerId("alice").build());
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/v1/orders/id/7").with(token("alice", "orders:read")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.customerId").value("alice"));
        }
        verify(service, times(1)).findById(7); // second owner request uses a real Spring cache interceptor
        mvc.perform(get("/api/v1/orders/id/7").with(token("bob", "orders:read")))
                .andExpect(status().isForbidden());
        verify(service, times(1)).findById(7);
        verify(repository).existsByIdAndCustomerId(7, "bob");
    }

    @Test void missingAndMalformedIdentityCannotReachOrderReads() throws Exception {
        mvc.perform(get("/api/v1/orders/id/7")).andExpect(status().isUnauthorized());
        for (Object identity : new Object[]{123, " ", java.util.List.of("alice")}) {
            mvc.perform(get("/api/v1/orders/id/7").with(token(identity, "orders:read")))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/orders/id/7").with(jwt()
                .authorities(new SimpleGrantedAuthority("SCOPE_orders:read"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository, service);
    }

    @Test void customerListingAndCreationUseRequestOwnership() throws Exception {
        mvc.perform(get("/api/v1/orders/customer/alice").with(token("bob", "orders:read")))
                .andExpect(status().isForbidden());
        String body = """
                {"reference":"ref-1","amount":12.0,"paymentMethod":"CREDIT_CARD",
                 "customerId":"alice","products":[{"productId":1,"quantity":1}]}
                """;
        mvc.perform(post("/api/v1/orders").contentType("application/json").content(body)
                .with(token("bob", "orders:write"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/orders").contentType("application/json").content(body)
                .with(token("alice", "orders:read"))).andExpect(status().isForbidden());
        verifyNoInteractions(service);
        mvc.perform(get("/api/v1/orders/customer/alice").with(token("alice", "orders:read")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/orders").contentType("application/json").content(body)
                .with(token("alice", "orders:write"))).andExpect(status().isCreated());
        verify(service).createOrder(any());
    }

    @Test void orderLinesRequireOwnershipOfPersistedReference() throws Exception {
        when(repository.existsByReferenceAndCustomerId("ref-1", "alice")).thenReturn(true);
        mvc.perform(get("/api/v1/order-lines/order/ref-1").with(token("bob", "orders:read")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(lines);
        mvc.perform(get("/api/v1/order-lines/order/ref-1").with(token("alice", "orders:read")))
                .andExpect(status().isOk());
        verify(lines).findAllByOrderReference("ref-1", null, null);
    }

    @Test void internalCredentialIsLimitedToSagaStatus() throws Exception {
        mvc.perform(get("/api/v1/orders/reference/ref-1/saga-status")
                .with(httpBasic("order-service", "internal-test-password"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/orders/reference/ref-1/saga-status")
                .with(httpBasic("order-service", "wrong-password"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/orders/reference/ref-1/saga-status")
                .with(token("alice", "orders:read"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/orders/id/7")
                .with(httpBasic("order-service", "internal-test-password"))).andExpect(status().isForbidden());
        verify(service).findSagaStatusByReference("ref-1");
        verifyNoMoreInteractions(service);
    }

    @Test void unknownRoutesAndLogoutFailClosed() throws Exception {
        mvc.perform(post("/logout").with(token("operator", "ecommerce:admin")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/unknown").with(token("operator", "ecommerce:admin")))
                .andExpect(status().isForbidden());
    }

    @Test void reportsAndGlobalListingRequireAdmin() throws Exception {
        mvc.perform(get("/api/v1/orders").with(token("alice", "orders:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/orders/reports/daily?from=2026-12-01&to=2026-12-02")
                .with(token("alice", "orders:read"))).andExpect(status().isForbidden());
        verifyNoInteractions(service, reports);
        mvc.perform(get("/api/v1/orders").with(token("operator", "ecommerce:admin")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/orders/reports/daily?from=2026-12-01&to=2026-12-02")
                .with(token("operator", "ecommerce:admin"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/orders/id/7").with(token("operator", "ecommerce:admin")))
                .andExpect(status().isOk());
        verifyNoInteractions(repository);
    }

    private RequestPostProcessor token(Object customer, String scope) {
        return jwt().jwt(jwt -> jwt.claim("customer_id", customer))
                .authorities(new SimpleGrantedAuthority("SCOPE_" + scope));
    }

    @Configuration(proxyBeanMethods = false)
    static class CachedService {
        @Bean IOrderService rawOrders() { return mock(IOrderService.class); }
        @Bean ConcurrentMapCacheManager orderCache() { return new ConcurrentMapCacheManager("orderById"); }
        @Bean @Primary IOrderService cachedOrders(@Qualifier("rawOrders") IOrderService target,
                                                 ConcurrentMapCacheManager manager) {
            CacheableOperation.Builder operation = new CacheableOperation.Builder();
            operation.setCacheName("orderById");
            operation.setKey("#p0");
            NameMatchCacheOperationSource source = new NameMatchCacheOperationSource();
            source.addCacheMethod("findById", java.util.List.of(operation.build()));
            CacheInterceptor interceptor = new CacheInterceptor();
            interceptor.setCacheManager(manager);
            interceptor.setCacheOperationSource(source);
            interceptor.afterPropertiesSet();
            interceptor.afterSingletonsInstantiated();
            ProxyFactory proxy = new ProxyFactory(target);
            proxy.addAdvice(interceptor);
            return (IOrderService) proxy.getProxy();
        }
    }
}
