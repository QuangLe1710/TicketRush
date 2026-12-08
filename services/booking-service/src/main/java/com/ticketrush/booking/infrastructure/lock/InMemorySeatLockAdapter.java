package com.ticketrush.booking.infrastructure.lock;

import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toSet;

import com.ticketrush.booking.application.port.SeatLockPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Single-JVM seat lock. Good for local development and tests; NOT valid once you run more than
 * one booking-service instance (each instance would have its own map) – that is what Redis is for.
 * <p>
 * Multi-seat operations must be atomic ("check all seats, then lock all seats"). Redis gives us
 * that for free because it runs a Lua script on a single thread; here we emulate it with one mutex.
 * <p>
 * Why {@link ReentrantLock} rather than {@code synchronized}? On JDK 21, blocking inside a
 * {@code synchronized} block pins a virtual thread to its carrier thread; ReentrantLock does not.
 */
public class InMemorySeatLockAdapter implements SeatLockPort {

    private record SeatKey(long eventId, long seatId) {
    }

    private record Holder(String owner, Instant expiresAt) {
        boolean isActiveAt(Instant now) {
            return now.isBefore(expiresAt);
        }
    }

    private final ConcurrentMap<SeatKey, Holder> locks = new ConcurrentHashMap<>();
    private final ReentrantLock writeLock = new ReentrantLock();
    private final Clock clock;

    public InMemorySeatLockAdapter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public LockResult tryLockAll(long eventId, Collection<Long> seatIds, String owner, Duration ttl) {
        writeLock.lock();
        try {
            Instant now = clock.instant();
            Set<Long> conflicts = seatIds.stream()
                    .filter(seatId -> isLockedByOther(locks.get(new SeatKey(eventId, seatId)), owner, now))
                    .collect(toCollection(TreeSet::new));
            if (!conflicts.isEmpty()) {
                return LockResult.conflict(conflicts);
            }
            Holder holder = new Holder(owner, now.plus(ttl));
            seatIds.forEach(seatId -> locks.put(new SeatKey(eventId, seatId), holder));
            return LockResult.success();
        } finally {
            writeLock.unlock();
        }
    }

    @Override
    public boolean isHeldByOwner(long eventId, Collection<Long> seatIds, String owner) {
        Instant now = clock.instant();
        return seatIds.stream().allMatch(seatId -> {
            Holder holder = locks.get(new SeatKey(eventId, seatId));
            return holder != null && holder.owner().equals(owner) && holder.isActiveAt(now);
        });
    }

    @Override
    public void unlockAll(long eventId, Collection<Long> seatIds, String owner) {
        writeLock.lock();
        try {
            seatIds.forEach(seatId -> locks.computeIfPresent(new SeatKey(eventId, seatId),
                    (key, holder) -> holder.owner().equals(owner) ? null : holder));
        } finally {
            writeLock.unlock();
        }
    }

    @Override
    public Set<Long> findLocked(long eventId, Collection<Long> seatIds) {
        Instant now = clock.instant();
        return seatIds.stream()
                .filter(seatId -> {
                    Holder holder = locks.get(new SeatKey(eventId, seatId));
                    return holder != null && holder.isActiveAt(now);
                })
                .collect(toSet());
    }

    private static boolean isLockedByOther(Holder holder, String owner, Instant now) {
        return holder != null && holder.isActiveAt(now) && !holder.owner().equals(owner);
    }
}
