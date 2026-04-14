package com.org.otp.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.r2dbc.config.EnableR2dbcAuditing;
import org.springframework.data.r2dbc.repository.config.EnableR2dbcRepositories;

@Configuration
@EnableR2dbcRepositories(basePackages = "com.org.otp.repository")
@EnableR2dbcAuditing
public class R2dbcConfig {
    // Spring Boot auto-configures ConnectionFactory from application-*.yml
    // Custom converters or dialect overrides can be added here if needed
}
