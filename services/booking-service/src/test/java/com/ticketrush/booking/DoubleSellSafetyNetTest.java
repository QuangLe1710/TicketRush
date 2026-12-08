package com.ticketrush.booking;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketrush.booking.application.BookingService;
import com.ticketrush.booking.application.port.SeatLockPort;
import com.ticketrush.booking.domain.Booking;
import com.ticketrush.booking.domain.BookingException;
import com.ticketrush.booking.domain.BookingStatus;
import com.ticketrush.booking.domain.SeatStatus;
import com.ticketrush.booking.infrastructure.persistence.BookingRepository;
import com.ticketrush.booking.infrastructure.persistence.SeatRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Chaos test for layer 2 of the concurrency strategy: the seat lock is deliberately broken
 * (it grants every request), so several users hold the SAME seat. Only {@code @Version}
 * optimistic locking stands between us and a double sale.
 */
@SpringBootTest(properties = "ticketrush.expiry-job.enabled=false")
class DoubleSellSafetyNetTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class BrokenLockConfig {

        /** Simulates a lost distributed lock (expired TTL, Redis failover, bug...). */
        @Bean
        @Primary
        SeatLockPort alwaysGrantingSeatLock() {
            return new SeatLockPort() {
                @Override
                public LockResult tryLockAll(long eventId, Collection<Long> seatIds, String owner, Duration ttl) {
                    return LockResult.success();
                }

                @Override
                public boolean isHeldByOwner(long eventId, Collection<Long> seatIds, String owner) {
                    return true;
                }

                @Override
                public void unlockAll(long eventId, Collection<Long> seatIds, String owner) {
                }

                @Override
                public Set<Long> findLocked(long eventId, Collection<Long> seatIds) {
                    return Set.of();
                }
            };
        }
    }

    @Autowired
    private BookingService bookingService;
    @Autowired
    private SeatRepository seatRepository;
    @Autowired
    private BookingRepository bookingRepository;

    @Test
    void optimisticLockingPreventsDoubleSellingWhenTheSeatLockFails() throws Exception {
        long seat = seatRepository.findAllByEventIdOrderByIdAsc(1L).stream()
                .filter(s -> s.getCode().equals("E5")).findFirst().orElseThrow().getId();
        int buyers = 8;
        List<Booking> holds = IntStream.range(0, buyers)
                .mapToObj(i -> bookingService.holdSeats(1L, "buyer-" + i, Set.of(seat)))
                .toList();
        assertThat(holds).as("broken lock lets everybody hold the seat").hasSize(buyers);

        AtomicInteger confirmed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (Booking hold : holds) {
                futures.add(executor.submit(() -> {
                    start.await();
                    try {
                        bookingService.confirm(hold.getId(), hold.getUserId());
                        confirmed.incrementAndGet();
                    } catch (BookingException.SeatUnavailable e) {
                        rejected.incrementAndGet();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, SECONDS);
            }
        }

        assertThat(confirmed).as("exactly one buyer gets the seat").hasValue(1);
        assertThat(rejected).hasValue(buyers - 1);
        assertThat(seatRepository.findById(seat).orElseThrow().getStatus()).isEqualTo(SeatStatus.SOLD);
        assertThat(holds.stream().map(h -> bookingRepository.findById(h.getId()).orElseThrow().getStatus())
                .filter(BookingStatus.CONFIRMED::equals)).hasSize(1);
    }
}
