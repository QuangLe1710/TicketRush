package com.ticketrush.booking.application.port;

import java.time.Duration;
import java.util.Collection;
import java.util.Set;

/**
 * Outbound port (hexagonal architecture) for short-lived seat holds.
 * <p>
 * The application layer only knows this interface. Adapters decide HOW the lock is stored:
 * {@code InMemorySeatLockAdapter} (single JVM, no infrastructure needed) or
 * {@code RedisSeatLockAdapter} (shared by every booking-service instance).
 */
public interface SeatLockPort {

    /**
     * All-or-nothing: either every seat is locked for {@code owner}, or none is.
     * Re-locking seats already owned by {@code owner} refreshes their TTL.
     */
    LockResult tryLockAll(long eventId, Collection<Long> seatIds, String owner, Duration ttl);

    /** True only if every seat is still locked by {@code owner} (i.e. the hold has not expired). */
    boolean isHeldByOwner(long eventId, Collection<Long> seatIds, String owner);

    /** Releases the seats locked by {@code owner}; locks owned by anyone else are left untouched. */
    void unlockAll(long eventId, Collection<Long> seatIds, String owner);

    /** Subset of {@code seatIds} currently locked by anyone. Used to render the seat map. */
    Set<Long> findLocked(long eventId, Collection<Long> seatIds);

    record LockResult(boolean acquired, Set<Long> conflictingSeatIds) {

        public static LockResult success() {
            return new LockResult(true, Set.of());
        }

        public static LockResult conflict(Set<Long> conflictingSeatIds) {
            return new LockResult(false, Set.copyOf(conflictingSeatIds));
        }
    }
}
