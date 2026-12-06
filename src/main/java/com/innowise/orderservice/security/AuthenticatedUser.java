package com.innowise.orderservice.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

public record AuthenticatedUser(Long id, boolean admin) {

    public static final String USER_ID_CLAIM = "userId";

    private static final String ADMIN_AUTHORITY = "ROLE_ADMIN";

    public static AuthenticatedUser from(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new AccessDeniedException("JWT authentication is required");
        }

        boolean admin = authentication.getAuthorities().stream()
                .anyMatch(authority -> ADMIN_AUTHORITY.equals(authority.getAuthority()));
        Long id = parseId(jwt.getClaim(USER_ID_CLAIM));

        if (id == null && !admin) {
            throw new AccessDeniedException(
                    "Token does not contain a valid '" + USER_ID_CLAIM + "' claim");
        }
        return new AuthenticatedUser(id, admin);
    }

    private static Long parseId(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text) {
            try {
                return Long.valueOf(text.trim());
            } catch (NumberFormatException exception) {
                return null;
            }
        }
        return null;
    }
}
