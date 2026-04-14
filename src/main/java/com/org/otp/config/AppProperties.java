package com.org.otp.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "otp")
@Data
public class AppProperties {

    private Defaults defaults = new Defaults();
    private ExpirySweeper expirySweeper = new ExpirySweeper();
    private Hmac hmac = new Hmac();

    @Data
    public static class Defaults {
        private int length = 6;
        private int expirySeconds = 300;
        private int maxAttempts = 5;
        private int maxResends = 3;
        private int resendCooldownSeconds = 30;
    }

    @Data
    public static class ExpirySweeper {
        private String cron = "0 */1 * * * *";
        private int batchSize = 500;
    }

    @Data
    public static class Hmac {
        private String secretKey;
    }
}
