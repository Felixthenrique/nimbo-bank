package com.nimbo.security;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SecurityProperties.class)
class SecurityConfig {

    // Injectable clock: expiry and lockout tests provide a @Primary clock and advance time.
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
