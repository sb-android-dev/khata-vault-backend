package com.sbdev.billing.common;

import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * RFC 9562 UUIDv7 (time-ordered), used as the {@code _id} of every synced collection.
 *
 * <pre>
 *  48 bits unix_ts_ms | 4 bits version (7) | 12 bits counter | 2 bits variant | 62 bits random
 * </pre>
 *
 * Monotonic per generator (RFC 9562 §6.2 method 1): the 12-bit {@code rand_a} field is a counter
 * seeded randomly each new millisecond and incremented within the same millisecond; on counter
 * overflow the timestamp is advanced by 1 ms, and a clock that moves backwards is ignored.
 * Uses {@link ReentrantLock} rather than {@code synchronized} so virtual threads are not pinned on Java 21.
 */
public final class UuidV7Generator {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int COUNTER_MAX = 0xFFF;
    /** Seed the counter in the lower half so a burst within one ms has headroom before overflow. */
    private static final int COUNTER_SEED_BOUND = 0x800;
    private static final UuidV7Generator DEFAULT = new UuidV7Generator();

    private final ReentrantLock lock = new ReentrantLock();
    private long lastMillis = -1;
    private int counter;

    UuidV7Generator() {
    }

    /** New UUIDv7 as a lower-case 36-character string. */
    public static String generate() {
        return DEFAULT.next(System.currentTimeMillis()).toString();
    }

    public static UUID generateUuid() {
        return DEFAULT.next(System.currentTimeMillis());
    }

    /** Unix epoch milliseconds embedded in a UUIDv7. */
    public static long extractMillis(UUID uuid) {
        if (uuid.version() != 7) {
            throw new IllegalArgumentException("not a UUIDv7: " + uuid);
        }
        return uuid.getMostSignificantBits() >>> 16;
    }

    UUID next(long nowMillis) {
        long millis;
        int seq;
        lock.lock();
        try {
            if (nowMillis > lastMillis) {
                lastMillis = nowMillis;
                counter = RANDOM.nextInt(COUNTER_SEED_BOUND);
            } else if (counter < COUNTER_MAX) {
                counter++;
            } else {
                lastMillis++;
                counter = RANDOM.nextInt(COUNTER_SEED_BOUND);
            }
            millis = lastMillis;
            seq = counter;
        } finally {
            lock.unlock();
        }
        long msb = ((millis & 0xFFFF_FFFF_FFFFL) << 16) | 0x7000L | seq;
        long lsb = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new UUID(msb, lsb);
    }
}
