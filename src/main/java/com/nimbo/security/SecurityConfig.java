package com.nimbo.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
@EnableConfigurationProperties(SecurityProperties.class)
class SecurityConfig {

    // Injectable clock: expiry and lockout tests provide a @Primary clock and advance time.
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
