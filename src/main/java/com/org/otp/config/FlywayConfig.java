package com.org.otp.config;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.springframework.boot.autoconfigure.flyway.FlywayProperties;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Explicit Flyway configuration for Spring WebFlux.
 *
 * Spring Boot's FlywayAutoConfiguration does not reliably trigger in a pure
 * reactive (WebFlux + R2DBC) application because DataSourceAutoConfiguration
 * may be skipped. This bean ensures Flyway always runs at startup, using the
 * JDBC DataSource credentials from spring.datasource.* properties.
 */
@Configuration
@EnableConfigurationProperties({DataSourceProperties.class, FlywayProperties.class})
@Slf4j
public class FlywayConfig {

    @Bean(initMethod = "migrate")
    public Flyway flyway(DataSourceProperties dataSourceProperties, FlywayProperties flywayProperties) {
        log.info("Running Flyway migrations from {}", flywayProperties.getLocations());
        return Flyway.configure()
                .dataSource(
                        dataSourceProperties.getUrl(),
                        dataSourceProperties.getUsername(),
                        dataSourceProperties.getPassword())
                .locations(flywayProperties.getLocations().toArray(new String[0]))
                .baselineOnMigrate(flywayProperties.isBaselineOnMigrate())
                .load();
    }
}
