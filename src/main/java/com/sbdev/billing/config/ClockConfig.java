package com.sbdev.billing.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Single source of "now" for the whole app. Inject {@link Clock} instead of calling
 * {@code Instant.now()} / {@code LocalDate.now()} so tests can pin time
 * (90-day tombstone expiry, FY rollover, cross-month checks).
 */
@Configuration(proxyBeanMethods = false)
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
