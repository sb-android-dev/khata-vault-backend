package com.sbdev.billing.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;

class UuidV7GeneratorTest {

    private static final long T = 1_766_200_000_000L; // 2025-12-20

    @Test
    void hasVersion7AndRfcVariantAndEmbedsTimestamp() {
        UUID uuid = new UuidV7Generator().next(T);
        assertThat(uuid.version()).isEqualTo(7);
        assertThat(uuid.variant()).isEqualTo(2);
        assertThat(UuidV7Generator.extractMillis(uuid)).isEqualTo(T);
    }

    @Test
    void stringFormIsLowerCaseCanonical() {
        String id = UuidV7Generator.generate();
        assertThat(id).matches("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$");
    }

    @Test
    void isStrictlyIncreasingWithinTheSameMillisecondIncludingCounterOverflow() {
        UuidV7Generator gen = new UuidV7Generator();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) { // > 4096 forces counter overflow into the next ms
            ids.add(gen.next(T).toString());
        }
        assertThat(ids).isSorted().doesNotHaveDuplicates();
        assertThat(UuidV7Generator.extractMillis(UUID.fromString(ids.getLast()))).isGreaterThan(T);
    }

    @Test
    void ignoresClockGoingBackwards() {
        UuidV7Generator gen = new UuidV7Generator();
        String first = gen.next(T).toString();
        String second = gen.next(T - 5_000).toString();
        assertThat(second).isGreaterThan(first);
    }

    @Test
    void sortsByCreationTimeAcrossMilliseconds() {
        UuidV7Generator gen = new UuidV7Generator();
        String a = gen.next(T).toString();
        String b = gen.next(T + 1).toString();
        String c = gen.next(T + 86_400_000L).toString();
        assertThat(List.of(a, b, c)).isSorted();
    }

    @Test
    void uniqueUnderVirtualThreadConcurrency() throws Exception {
        Set<String> ids = ConcurrentHashMap.newKeySet();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20_000; i++) {
                executor.submit(() -> ids.add(UuidV7Generator.generate()));
            }
        }
        assertThat(ids).hasSize(20_000);
        assertThat(new HashSet<>(ids)).hasSize(20_000);
    }
}
