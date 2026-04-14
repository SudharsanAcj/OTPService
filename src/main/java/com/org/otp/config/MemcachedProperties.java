package com.org.otp.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "memcached")
@Data
public class MemcachedProperties {

    private String servers = "localhost:11211";
    private long operationTimeoutMs = 500;
    private int maxReconnectDelaySeconds = 30;
    private int connectionPoolSize = 1;
}
