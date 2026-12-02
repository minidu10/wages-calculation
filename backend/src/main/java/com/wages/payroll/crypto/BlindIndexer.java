package com.wages.payroll.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

import javax.crypto.Mac;
import javax.crypto.SecretKey;

/**
 * Keyed HMAC-SHA256 "blind index": lets the database enforce uniqueness / look up an encrypted
 * value (e.g. NIC) without ever storing or seeing the plaintext. Uses a key separate from the
 * encryption key.
 */
public final class BlindIndexer {

    private final SecretKey key;

    public BlindIndexer(SecretKey key) {
        if (key.getEncoded() == null || key.getEncoded().length < 32) {
            throw new IllegalArgumentException("blind index key must be at least 32 bytes");
        }
        this.key = key;
    }

    public byte[] index(String normalisedValue) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(normalisedValue.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC failed", e);
        }
    }
}
