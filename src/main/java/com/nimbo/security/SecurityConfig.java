package com.nimbo.security;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SecurityProperties.class)
class SecurityConfig {

    // Relógio injetável: os testes de expiração e bloqueio registram um relógio @Primary e avançam o tempo.
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
