package com.innowise.orderservice.security;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

public final class TestJwt {

    private TestJwt() {
    }

    public static RequestPostProcessor admin() {
        return SecurityMockMvcRequestPostProcessors.jwt()
                .jwt(jwt -> jwt.claim(AuthenticatedUser.USER_ID_CLAIM, 1L))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    public static RequestPostProcessor user(long id) {
        return SecurityMockMvcRequestPostProcessors.jwt()
                .jwt(jwt -> jwt.claim(AuthenticatedUser.USER_ID_CLAIM, id))
                .authorities(new SimpleGrantedAuthority("ROLE_USER"));
    }
}
