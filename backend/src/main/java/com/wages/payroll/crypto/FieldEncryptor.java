package com.wages.payroll.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-256-GCM application-level encryption for PII columns (NIC, bank account).
 * <p>
 * Stored layout: {@code [format=1][keyId][12-byte IV][ciphertext || 16-byte tag]}.
 * The associated data (AAD) binds a ciphertext to its column and row (e.g.
 * {@code employees.nic:EPF123}), so a ciphertext copied onto another employee fails to decrypt.
 */
public final class FieldEncryptor {

    private static final byte FORMAT_V1 = 1;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final byte keyId;
    private final SecureRandom random = new SecureRandom();

    public FieldEncryptor(SecretKey key, int keyId) {
        if (key.getEncoded() == null || key.getEncoded().length != 32) {
            throw new IllegalArgumentException("AES-256 requires a 32-byte key");
        }
        if (keyId < 1 || keyId > 127) {
            throw new IllegalArgumentException("keyId must be 1..127");
        }
        this.key = key;
        this.keyId = (byte) keyId;
    }

    public byte[] encrypt(String plaintext, String associatedData) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(2 + IV_BYTES + ct.length)
                    .put(FORMAT_V1).put(keyId).put(iv).put(ct).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("encryption failed", e);
        }
    }

    public String decrypt(byte[] blob, String associatedData) {
        if (blob == null || blob.length < 2 + IV_BYTES + TAG_BITS / 8 || blob[0] != FORMAT_V1) {
            throw new IllegalArgumentException("unrecognised ciphertext format");
        }
        if (blob[1] != keyId) {
            throw new IllegalArgumentException("ciphertext was produced with key id " + blob[1]);
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, blob, 2, IV_BYTES));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            byte[] pt = cipher.doFinal(blob, 2 + IV_BYTES, blob.length - 2 - IV_BYTES);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new DecryptionFailedException("decryption failed (wrong key, wrong row, or tampered data)", e);
        }
    }
}
