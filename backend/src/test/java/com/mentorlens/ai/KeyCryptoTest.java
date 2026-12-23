package com.mentorlens.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class KeyCryptoTest {
    private static final String JWT = "test-only-secret-test-only-secret-0123456789";
    private final KeyCrypto crypto = new KeyCrypto("", JWT);

    @Test
    void roundTripWithADifferentIvEachTime() {
        String a = crypto.encrypt("sk-test-1234567890");
        String b = crypto.encrypt("sk-test-1234567890");
        assertThat(a).isNotEqualTo(b).doesNotContain("sk-test");
        assertThat(Base64.getDecoder().decode(a)).hasSizeGreaterThan(12 + 16);
        assertThat(java.util.Arrays.copyOf(Base64.getDecoder().decode(a), 12))
                .isNotEqualTo(java.util.Arrays.copyOf(Base64.getDecoder().decode(b), 12));
        assertThat(crypto.decrypt(a)).isEqualTo("sk-test-1234567890");
        assertThat(crypto.decrypt(b)).isEqualTo("sk-test-1234567890");
    }

    @Test
    void changedTextOrAnotherSecretFails() {
        String sealed = crypto.encrypt("sk-test-1234567890");
        byte[] bytes = Base64.getDecoder().decode(sealed);
        bytes[bytes.length - 1] ^= 1;
        assertThatThrownBy(() -> crypto.decrypt(Base64.getEncoder().encodeToString(bytes)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new KeyCrypto("another secret", JWT).decrypt(sealed))
                .isInstanceOf(IllegalStateException.class);
    }
}
