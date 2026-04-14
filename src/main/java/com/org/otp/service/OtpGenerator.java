package com.org.otp.service;

import org.springframework.stereotype.Service;

import java.security.SecureRandom;

/**
 * Cryptographically secure OTP generation.
 * Uses SecureRandom to generate digit-only OTPs of configurable length (4–9 digits).
 */
@Service
public class OtpGenerator {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * Generates a numeric OTP of the given length.
     *
     * @param length number of digits (4–9)
     * @return zero-padded OTP string
     */
    public String generate(int length) {
        if (length < 4 || length > 9) {
            throw new IllegalArgumentException("OTP length must be between 4 and 9, got: " + length);
        }
        int min = (int) Math.pow(10, length - 1);
        int max = (int) Math.pow(10, length) - 1;
        int otp = min + SECURE_RANDOM.nextInt(max - min + 1);
        return String.format("%0" + length + "d", otp);
    }
}
