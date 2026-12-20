package com.sbdev.billing.config;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Immutable, validated {@code billing.*} configuration.
 */
@Validated
@ConfigurationProperties(prefix = "billing")
public record AppProperties(
        @Valid @NotNull @DefaultValue Sync sync,
        @Valid @NotNull @DefaultValue Gstin gstin,
        @Valid @NotNull @DefaultValue Cors cors,
        @Valid @NotNull @DefaultValue Firebase firebase) {

    public record Sync(
            @Min(1) @Max(500) @DefaultValue("150") int maxPushBatch,
            @Min(1) @Max(1000) @DefaultValue("200") int maxPullLimit,
            @Min(1) @DefaultValue("90") int tombstoneRetentionDays) {
    }

    public record Gstin(
            @NotBlank @DefaultValue("mock") String provider,
            @Min(1) @DefaultValue("25") int dailyLimitPerUser) {
    }

    public record Cors(
            @NotNull @DefaultValue List<String> allowedOrigins) {
    }

    /**
     * Exactly one of the two should be set; resolved in {@code FirebaseConfig} (Phase 4).
     */
    public record Firebase(
            String serviceAccountJson,
            String serviceAccountJsonBase64) {
    }
}
