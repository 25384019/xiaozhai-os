package com.xiaozhaios.kernel.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/**
 * Server-side ID and cryptographic hash generator.
 * All IDs strictly stay within VARCHAR(36) using short domain prefixes.
 */
public final class IdGenerator {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private IdGenerator() {
    }

    /**
     * Generates a prefixed ID with total length <= 36 (e.g., prefix "doc_" + 32 hex chars = 36).
     */
    public static String nextId(String prefix) {
        String raw = UUID.randomUUID().toString().replace("-", "");
        if (prefix == null || prefix.isEmpty()) {
            return raw;
        }
        String normalized = prefix.endsWith("_") ? prefix : prefix + "_";
        int maxSuffix = Math.max(8, 36 - normalized.length());
        return normalized + raw.substring(0, Math.min(raw.length(), maxSuffix));
    }

    public static String nextTraceId() {
        return "trc_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    }

    /**
     * Generates a high-entropy URL-safe opaque Bearer token (256-bit).
     */
    public static String nextBearerToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return "xz_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Computes lowercase SHA-256 hex digest (64 chars).
     */
    public static String sha256Hex(String input) {
        return sha256Hex(input.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input);
            char[] out = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                out[i * 2] = HEX[v >>> 4];
                out[i * 2 + 1] = HEX[v & 0x0F];
            }
            return new String(out);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
