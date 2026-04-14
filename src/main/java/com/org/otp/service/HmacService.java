package com.org.otp.service;

import com.org.otp.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * HMAC-SHA256 signing for OTP integrity verification.
 * Signs: (tenantId + "|" + identifierHash + "|" + otpHash + "|" + createdAtEpoch)
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HmacService {

    private static final String ALGORITHM = "HmacSHA256";
    private final AppProperties appProperties;

    public String sign(String tenantId, String identifierHash, String otpHash, long createdAtEpoch) {
        String payload = tenantId + "|" + identifierHash + "|" + otpHash + "|" + createdAtEpoch;
        return computeHmac(payload);
    }

    public boolean verify(String tenantId, String identifierHash, String otpHash,
                          long createdAtEpoch, String expectedHmac) {
        String computed = sign(tenantId, identifierHash, otpHash, createdAtEpoch);
        return MessageDigest.isEqual(
                computed.getBytes(StandardCharsets.UTF_8),
                expectedHmac.getBytes(StandardCharsets.UTF_8));
    }

    private String computeHmac(String payload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            SecretKeySpec keySpec = new SecretKeySpec(
                    appProperties.getHmac().getSecretKey().getBytes(StandardCharsets.UTF_8),
                    ALGORITHM);
            mac.init(keySpec);
            byte[] hmacBytes = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return bytesToHex(hmacBytes);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC computation failed", e);
        }
    }

    private String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
