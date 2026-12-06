package com.innowise.orderservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthenticatedUserTest {

    private JwtAuthenticationToken token(Object userId, String... roles) {
        Jwt.Builder builder = Jwt.withTokenValue("token").header("alg", "none").subject("someone");
        if (userId != null) {
            builder.claim(AuthenticatedUser.USER_ID_CLAIM, userId);
        }
        List<GrantedAuthority> authorities = java.util.Arrays.stream(roles)
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
        return new JwtAuthenticationToken(builder.build(), authorities);
    }

    @Test
    void from_shouldReadNumericIdAndRegularRole() {
        AuthenticatedUser user = AuthenticatedUser.from(token(10L, "ROLE_USER"));

        assertEquals(10L, user.id());
        assertFalse(user.admin());
    }

    @Test
    void from_shouldReadIdFromStringClaim() {
        assertEquals(10L, AuthenticatedUser.from(token("10", "ROLE_USER")).id());
    }

    @Test
    void from_shouldDetectAdmin() {
        assertTrue(AuthenticatedUser.from(token(1L, "ROLE_ADMIN")).admin());
    }

    @Test
    void from_shouldAllowAdminWithoutUserId() {
        AuthenticatedUser admin = AuthenticatedUser.from(token(null, "ROLE_ADMIN"));

        assertTrue(admin.admin());
        assertNull(admin.id());
    }

    @Test
    void from_shouldRejectRegularUserWithoutUserId() {
        assertThrows(AccessDeniedException.class,
                () -> AuthenticatedUser.from(token(null, "ROLE_USER")));
    }

    @Test
    void from_shouldRejectRegularUserWithMalformedUserId() {
        assertThrows(AccessDeniedException.class,
                () -> AuthenticatedUser.from(token("abc", "ROLE_USER")));
    }

    @Test
    void from_shouldRejectNonJwtAuthentication() {
        assertThrows(AccessDeniedException.class,
                () -> AuthenticatedUser.from(new TestingAuthenticationToken("user", "pw", "ROLE_ADMIN")));
    }
}
