package com.wages.payroll.crypto;

/**
 * A stored ciphertext failed authentication: wrong key, ciphertext moved to another row/column,
 * or tampering. Treated as a security event, never silently ignored.
 */
public class DecryptionFailedException extends IllegalStateException {

    public DecryptionFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
