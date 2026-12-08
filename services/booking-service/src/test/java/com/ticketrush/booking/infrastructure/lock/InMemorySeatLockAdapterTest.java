package com.ticketrush.booking.infrastructure.lock;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketrush.booking.application.port.SeatLockPort.LockResult;
import com.ticketrush.booking.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class InMemorySeatLockAdapterTest {

    private static final long EVENT = 1L;
    private static final Duration TTL = Duration.ofMinutes(5);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"));
    private final InMemorySeatLockAdapter lock = new InMemorySeatLockAdapter(clock);

    @Test
    @DisplayName("locks either all requested seats or none of them")
    void allOrNothing() {
        assertThat(lock.tryLockAll(EVENT, List.of(1L, 2L), "alice", TTL).acquired()).isTrue();

        LockResult bob = lock.tryLockAll(EVENT, List.of(2L, 3L), "bob", TTL);

        assertThat(bob.acquired()).isFalse();
        assertThat(bob.conflictingSeatIds()).containsExactly(2L);
        assertThat(lock.findLocked(EVENT, List.of(3L))).as("seat 3 must not stay half-locked").isEmpty();
    }

    @Test
    void ownerCanRelockItsOwnSeatsToRefreshTheTtl() {
        lock.tryLockAll(EVENT, List.of(1L), "alice", TTL);
        clock.advance(Duration.ofMinutes(4));

        assertThat(lock.tryLockAll(EVENT, List.of(1L), "alice", TTL).acquired()).isTrue();
        clock.advance(Duration.ofMinutes(4));

        assertThat(lock.isHeldByOwner(EVENT, List.of(1L), "alice")).isTrue();
    }

    @Test
    void onlyTheOwnerCanRelease() {
        lock.tryLockAll(EVENT, List.of(1L), "alice", TTL);

        lock.unlockAll(EVENT, List.of(1L), "mallory");
        assertThat(lock.isHeldByOwner(EVENT, List.of(1L), "alice")).isTrue();

        lock.unlockAll(EVENT, List.of(1L), "alice");
        assertThat(lock.findLocked(EVENT, List.of(1L))).isEmpty();
    }

    @Test
    void expiredHoldIsFreeForSomeoneElse() {
        lock.tryLockAll(EVENT, List.of(1L), "alice", TTL);
        clock.advance(TTL);

        assertThat(lock.isHeldByOwner(EVENT, List.of(1L), "alice")).isFalse();
        assertThat(lock.tryLockAll(EVENT, List.of(1L), "bob", TTL).acquired()).isTrue();
    }

    @Test
    void sameSeatIdInAnotherEventIsIndependent() {
        lock.tryLockAll(EVENT, List.of(1L), "alice", TTL);

        assertThat(lock.tryLockAll(EVENT + 1, List.of(1L), "bob", TTL).acquired()).isTrue();
    }

    @RepeatedTest(5)
    @DisplayName("1,000 users rushing the same two seats -> exactly one winner")
    void exactlyOneWinnerUnderContention() throws Exception {
        int users = 1_000;
        AtomicInteger winners = new AtomicInteger();

        runConcurrently(users, i -> {
            if (lock.tryLockAll(EVENT, List.of(10L, 11L), "user-" + i, TTL).acquired()) {
                winners.incrementAndGet();
            }
        });

        assertThat(winners).hasValue(1);
    }

    @RepeatedTest(5)
    @DisplayName("overlapping requests never give one seat to two users")
    void winnersNeverShareASeat() throws Exception {
        int users = 500;
        Map<String, List<Long>> won = new ConcurrentHashMap<>();

        runConcurrently(users, i -> {
            long first = 1 + (i % 9);            // everyone wants a pair of adjacent seats among 1..10
            List<Long> pair = List.of(first, first + 1);
            if (lock.tryLockAll(EVENT, pair, "user-" + i, TTL).acquired()) {
                won.put("user-" + i, pair);
            }
        });

        Set<Long> seen = new HashSet<>();
        won.values().forEach(pair -> pair.forEach(seat ->
                assertThat(seen.add(seat)).as("seat %d was given to two users", seat).isTrue()));
        assertThat(won).isNotEmpty();
    }

    /** Starts every task at the same instant (latch) on virtual threads, then waits for all of them. */
    private static void runConcurrently(int tasks, IntTask task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    start.await();
                    task.run(index);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, SECONDS);
            }
        }
    }

    @FunctionalInterface
    private interface IntTask {
        void run(int index);
    }
}
