package com.forsaken.ecommerce.order.configs.security;

import com.forsaken.ecommerce.common.security.CustomerIdentity;
import com.forsaken.ecommerce.order.order.repository.IOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/** Authorization runs before invoking cached order and order-line business methods. */
@Component("orderOwnership")
@Profile("k8s")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequiredArgsConstructor
public class OrderOwnership {
    private final IOrderRepository orders;
    private final CustomerIdentity identity;

    public boolean ownsId(Authentication authentication, Integer orderId) {
        String customerId = identity.customerId(authentication);
        return customerId != null && orderId != null && orders.existsByIdAndCustomerId(orderId, customerId);
    }

    public boolean ownsReference(Authentication authentication, String reference) {
        String customerId = identity.customerId(authentication);
        return customerId != null && reference != null && orders.existsByReferenceAndCustomerId(reference, customerId);
    }
}
