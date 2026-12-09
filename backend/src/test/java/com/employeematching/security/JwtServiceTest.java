package com.employeematching.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    @Test
    void refusesMissingOrShortSecret() {
        assertThatThrownBy(() -> new JwtService(null, 1000)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtService("too-short", 1000)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void tokenSignedWithOtherKeyIsRejected() {
        JwtService ours = new JwtService("our-secret-key-that-is-at-least-32-bytes", 60_000);
        JwtService theirs = new JwtService("their-secret-key-that-is-at-least-32-byte", 60_000);

        String token = theirs.generateToken("a@b.com", 1L, "ADMIN");

        assertThat(ours.isTokenValid(token)).isFalse();
        assertThat(ours.isTokenValid(ours.generateToken("a@b.com", 1L, "ADMIN"))).isTrue();
    }
}
