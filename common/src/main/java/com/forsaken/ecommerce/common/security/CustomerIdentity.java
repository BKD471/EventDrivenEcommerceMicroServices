package com.forsaken.ecommerce.common.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.StringUtils;

/** Uses only a signed, issuer-managed claim. Request IDs and headers never establish identity. */
public final class CustomerIdentity {
    public String customerId(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken token) || !token.isAuthenticated()) {
            return null;
        }
        Object claim = token.getToken().getClaims().get("customer_id");
        return claim instanceof String value && StringUtils.hasText(value) ? value : null;
    }

    public boolean owns(Authentication authentication, String customerId) {
        String identity = customerId(authentication);
        return identity != null && identity.equals(customerId);
    }
}
