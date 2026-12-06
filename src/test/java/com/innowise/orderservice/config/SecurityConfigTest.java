package com.innowise.orderservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SecurityConfigTest {

    private final JwtAuthenticationConverter converter = new SecurityConfig().jwtAuthenticationConverter();

    private Set<String> authoritiesOf(Jwt jwt) {
        return converter.convert(jwt).getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    private Jwt.Builder jwt() {
        return Jwt.withTokenValue("token").header("alg", "none").subject("someone");
    }

    @Test
    void shouldMapRoleClaimToRoleAuthority() {
        assertEquals(Set.of("ROLE_ADMIN"), authoritiesOf(jwt().claim("role", "ADMIN").build()));
    }

    @Test
    void shouldMapRoleClaimGivenAsList() {
        assertEquals(Set.of("ROLE_USER"), authoritiesOf(jwt().claim("role", List.of("USER")).build()));
    }

    @Test
    void shouldIgnoreScopeClaim() {
        assertEquals(Set.of("ROLE_USER"),
                authoritiesOf(jwt().claim("role", "USER").claim("scope", "read write").build()));
    }

    @Test
    void shouldGrantNothingWhenRoleClaimIsMissing() {
        assertEquals(Set.of(), authoritiesOf(jwt().build()));
    }
}
