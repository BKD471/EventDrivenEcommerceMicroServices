package com.forsaken.ecommerce.product.controller;

import com.forsaken.ecommerce.product.configs.security.ProductApiSecurityConfiguration;
import com.forsaken.ecommerce.product.configs.security.ServiceSecurityConfiguration;
import com.forsaken.ecommerce.product.service.IProductService;
import com.forsaken.ecommerce.product.service.IS3Service;
import com.forsaken.ecommerce.product.service.ReservationReconciliationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ProductControllerImpl.class)
@Import({ServiceSecurityConfiguration.class, ProductApiSecurityConfiguration.class})
@ActiveProfiles("k8s")
@TestPropertySource(properties = {"ORDER_SERVICE_PASSWORD=test-secret", "batch.metadata.purge.enabled=false"})
class ProductApiSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean IProductService products;
    @MockBean IS3Service s3;
    @MockBean ReservationReconciliationService reservations;
    @MockBean JwtDecoder decoder;
    @MockBean com.forsaken.ecommerce.common.batch.ClusterJobLock clusterJobLock;

    @Test void anonymousAndInvalidBearerAreRejected() throws Exception {
        mvc.perform(get("/api/v1/products")).andExpect(status().isUnauthorized());
        when(decoder.decode("invalid")).thenThrow(new BadJwtException("invalid test token"));
        mvc.perform(get("/api/v1/products").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(products);
    }

    @Test void verifiedBearerScopeIsConvertedToCatalogAuthority() throws Exception {
        when(decoder.decode("catalog-token")).thenReturn(org.springframework.security.oauth2.jwt.Jwt
                .withTokenValue("catalog-token").header("alg", "RS256").subject("partner-user")
                .claim("scope", "catalog:read").build());
        mvc.perform(get("/api/v1/products/12").header("Authorization", "Bearer catalog-token"))
                .andExpect(status().isOk());
        verify(decoder).decode("catalog-token");
        verify(products).getProductById(12, true);
    }

    @Test void catalogScopeReachesOnlyReadEndpoints() throws Exception {
        for (String path : new String[]{"/api/v1/products", "/api/v1/products/12", "/api/v1/products/findAll", "/api/v1/products/category/3"}) {
            mvc.perform(get(path).param("signedUrl", "false")
                            .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_catalog:read"))))
                    .andExpect(status().isOk());
        }
        verify(products).getProductById(12, false);
        mvc.perform(get("/api/v1/products").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_orders:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/products/download-url").param("key", "secret.pdf")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_catalog:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/products/create").contentType(MediaType.APPLICATION_JSON).content("{}")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_catalog:read"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(s3);
    }

    @Test void administrativeBearerCanGenerateSignedUrlWithoutCsrf() throws Exception {
        mvc.perform(get("/api/v1/products/download-url").param("key", "image.png")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/products/create").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"book\",\"description\":\"book\",\"availableQuantity\":1,\"price\":10,\"categoryId\":1}")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isCreated());
        verify(s3).generatePresignedDownloadUrl("image.png");
        verify(products).createProduct(any());
    }

    @Test void internalCommandsRequireServiceCredentialAndCsrf() throws Exception {
        mvc.perform(post("/api/v1/products/purchase").contentType(MediaType.APPLICATION_JSON).content("[]"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/products/purchase").contentType(MediaType.APPLICATION_JSON).content("[]")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/products/purchase").contentType(MediaType.APPLICATION_JSON).content("[]")
                        .with(httpBasic("order-service", "wrong")).header("X-CSRF-TOKEN", "test-secret"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/products/purchase").contentType(MediaType.APPLICATION_JSON).content("[]")
                        .with(httpBasic("order-service", "test-secret")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(products);
        mvc.perform(post("/api/v1/products/purchase").contentType(MediaType.APPLICATION_JSON).content("[]")
                        .with(httpBasic("order-service", "test-secret")).header("X-CSRF-TOKEN", "test-secret"))
                .andExpect(status().isAccepted());
        mvc.perform(post("/api/v1/products/reservations/order-42/release")
                        .with(httpBasic("order-service", "test-secret")).header("X-CSRF-TOKEN", "test-secret"))
                .andExpect(status().isOk());
        verify(products).releaseReservation("order-42");
    }

    @Test void serviceCredentialCannotReadCatalogOrOperatorResources() throws Exception {
        mvc.perform(get("/api/v1/products").with(httpBasic("order-service", "test-secret")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/products/download-url").param("key", "image.png")
                        .with(httpBasic("order-service", "test-secret")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/products/reservations/order-42/reconciliation")
                        .with(httpBasic("order-service", "test-secret")))
                .andExpect(status().isOk());
        verify(reservations).findByOrderReference("order-42");
        verifyNoInteractions(products, s3);
    }

    @Test void unknownPathsAndMethodsAreDeniedEvenToAdmin() throws Exception {
        for (String path : new String[]{"/api/v1/products/unknown", "/api/v1/products/category/not-a-number", "/api/v1/products/12/extra", "/actuator/env"}) {
            mvc.perform(get(path).with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(delete("/api/v1/products/12").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/logout").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_ecommerce:admin"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(products, s3, reservations);
    }
}
