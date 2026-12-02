package com.wages.payroll.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

class FieldEncryptorTest {

    private static SecretKeySpec randomKey() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return new SecretKeySpec(k, "AES");
    }

    private final FieldEncryptor encryptor = new FieldEncryptor(randomKey(), 1);

    @Test
    void roundTripsAndNeverStoresPlaintext() {
        byte[] blob = encryptor.encrypt("199012345678", "employees.nic_encrypted:E1");
        assertThat(new String(blob, StandardCharsets.ISO_8859_1)).doesNotContain("199012345678");
        assertThat(blob[0]).isEqualTo((byte) 1);
        assertThat(blob[1]).isEqualTo((byte) 1);
        assertThat(encryptor.decrypt(blob, "employees.nic_encrypted:E1")).isEqualTo("199012345678");
    }

    @Test
    void samePlaintextEncryptsDifferentlyEachTime() {
        assertThat(encryptor.encrypt("123456789V", "a")).isNotEqualTo(encryptor.encrypt("123456789V", "a"));
    }

    @Test
    void ciphertextCopiedToAnotherRowOrColumnFailsToDecrypt() {
        byte[] blob = encryptor.encrypt("123456789V", "employees.nic_encrypted:E1");
        assertThatThrownBy(() -> encryptor.decrypt(blob, "employees.nic_encrypted:E2"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> encryptor.decrypt(blob, "employees.bank_account_encrypted:E1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void tamperingIsDetected() {
        byte[] blob = encryptor.encrypt("123456789V", "x");
        blob[blob.length - 1] ^= 0x01;
        assertThatThrownBy(() -> encryptor.decrypt(blob, "x")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void wrongKeyFails() {
        byte[] blob = encryptor.encrypt("123456789V", "x");
        assertThatThrownBy(() -> new FieldEncryptor(randomKey(), 1).decrypt(blob, "x"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new FieldEncryptor(randomKey(), 2).decrypt(blob, "x"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("key id");
    }

    @Test
    void rejectsShortKeys() {
        assertThatThrownBy(() -> new FieldEncryptor(new SecretKeySpec(new byte[16], "AES"), 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void blindIndexIsDeterministicAndKeyed() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        BlindIndexer a = new BlindIndexer(new SecretKeySpec(k, "HmacSHA256"));
        BlindIndexer b = new BlindIndexer(randomKey());
        assertThat(a.index("nic:123456789V")).isEqualTo(a.index("nic:123456789V")).hasSize(32);
        assertThat(a.index("nic:123456789V")).isNotEqualTo(b.index("nic:123456789V"));
    }
}
