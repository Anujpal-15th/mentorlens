package com.mentorlens.ai;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM for students' API keys, stored as base64(iv || ciphertext). The owner's id is the additional
 * data, so a sealed key copied to another user's row cannot be read.
 */
@Component
public class KeyCrypto {
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    // ponytail: without AI_KEY_SECRET the key comes from JWT_SECRET, so rotating JWT_SECRET makes saved keys
    // unreadable and students must save them again. Set AI_KEY_SECRET to rotate the two separately.
    KeyCrypto(@Value("${AI_KEY_SECRET:}") String secret, @Value("${app.jwt-secret}") String jwtSecret) {
        if (!secret.isBlank() && secret.length() < 32) {
            throw new IllegalStateException("AI_KEY_SECRET must be at least 32 characters");
        }
        String material = secret.isBlank() ? "mentorlens-ai-key:" + jwtSecret : secret;
        try {
            key = new SecretKeySpec(MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8)), "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String encrypt(String plain, UUID owner) {
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        try {
            byte[] sealed = cipher(Cipher.ENCRYPT_MODE, iv, owner).doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Throws when the text was changed, or was sealed with another secret or for another owner. */
    public String decrypt(String stored, UUID owner) {
        byte[] all = Base64.getDecoder().decode(stored);
        try {
            byte[] plain = cipher(Cipher.DECRYPT_MODE, java.util.Arrays.copyOf(all, IV_BYTES), owner)
                    .doFinal(all, IV_BYTES, all.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Saved key cannot be read", e);
        }
    }

    private Cipher cipher(int mode, byte[] iv, UUID owner) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
        c.updateAAD(owner.toString().getBytes(StandardCharsets.UTF_8));
        return c;
    }
}
