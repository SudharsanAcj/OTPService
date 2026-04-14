package com.org.otp.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.rubyeye.xmemcached.MemcachedClient;
import net.rubyeye.xmemcached.XMemcachedClientBuilder;
import net.rubyeye.xmemcached.utils.AddrUtil;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;

@Configuration
@RequiredArgsConstructor
@Slf4j
public class MemcachedConfig {

    private final MemcachedProperties props;

    @Bean(destroyMethod = "shutdown")
    public MemcachedClient memcachedClient() throws IOException {
        log.info("Connecting to Memcached at: {}", props.getServers());

        XMemcachedClientBuilder builder = new XMemcachedClientBuilder(
                AddrUtil.getAddresses(props.getServers()));

        builder.setOpTimeout(props.getOperationTimeoutMs());
        builder.setConnectionPoolSize(props.getConnectionPoolSize());
        builder.setConnectTimeout(3000);

        MemcachedClient client = builder.build();
        log.info("Memcached client connected successfully");
        return client;
    }
}
