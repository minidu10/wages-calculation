package com.wages.payroll.crypto;

import java.security.MessageDigest;
import java.util.Base64;

import javax.crypto.spec.SecretKeySpec;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Keys come from the environment (local: .env; AWS: Secrets Manager / KMS-decrypted env).
 * Startup fails if a key is missing, not 32 bytes, or if both keys are identical.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CryptoConfig.CryptoProperties.class)
public class CryptoConfig {

    @ConfigurationProperties("payroll.crypto")
    public record CryptoProperties(String fieldKey, int fieldKeyId, String blindIndexKey) {
    }

    @Bean
    FieldEncryptor fieldEncryptor(CryptoProperties props) {
        byte[] field = decode("payroll.crypto.field-key", props.fieldKey());
        byte[] blind = decode("payroll.crypto.blind-index-key", props.blindIndexKey());
        if (MessageDigest.isEqual(field, blind)) {
            throw new IllegalStateException("field-key and blind-index-key must be different keys");
        }
        return new FieldEncryptor(new SecretKeySpec(field, "AES"), props.fieldKeyId() == 0 ? 1 : props.fieldKeyId());
    }

    @Bean
    BlindIndexer blindIndexer(CryptoProperties props) {
        return new BlindIndexer(new SecretKeySpec(decode("payroll.crypto.blind-index-key", props.blindIndexKey()),
                "HmacSHA256"));
    }

    private static byte[] decode(String name, String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(name + " is not configured");
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(name + " must be base64", e);
        }
        if (key.length != 32) {
            throw new IllegalStateException(name + " must decode to exactly 32 bytes (got " + key.length + ")");
        }
        return key;
    }
}
