package com.ticketrush.booking;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.booking.application.BookingService;
import com.ticketrush.booking.application.SeatView;
import com.ticketrush.booking.domain.BookingException;
import com.ticketrush.booking.infrastructure.persistence.SeatRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Full Spring context + embedded H2 + in-memory lock. Each test uses its own seats because the
 * context (and its database) is shared by all tests of this class.
 */
@SpringBootTest(properties = "ticketrush.expiry-job.enabled=false")
@AutoConfigureMockMvc
class BookingApiIntegrationTest {

    private static final String USER = "X-User-Id";
    private static final long EVENT = 1L;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private BookingService bookingService;
    @Autowired
    private SeatRepository seatRepository;

    @Test
    void seatGoesFromAvailableToHeldToSold() throws Exception {
        long seat = seatId("A1");

        String location = hold("alice", seat)
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.totalAmount").value(3_500_000))
                .andReturn().getResponse().getHeader("Location");
        assertThat(availabilityOf(seat)).isEqualTo(SeatView.Availability.HELD);

        mvc.perform(post(location + "/confirm").header(USER, "alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        assertThat(availabilityOf(seat)).isEqualTo(SeatView.Availability.SOLD);

        hold("bob", seat)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SEAT_UNAVAILABLE"))
                .andExpect(jsonPath("$.seatIds[0]").value(seat));
    }

    @Test
    void cancellingReleasesTheSeatForOthers() throws Exception {
        long seat = seatId("A2");
        String location = hold("alice", seat).andReturn().getResponse().getHeader("Location");
        hold("bob", seat).andExpect(status().isConflict());

        mvc.perform(post(location + "/cancel").header(USER, "alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(availabilityOf(seat)).isEqualTo(SeatView.Availability.AVAILABLE);
        hold("bob", seat).andExpect(status().isCreated());
    }

    @Test
    void bookingsAreOnlyVisibleToTheirOwner() throws Exception {
        String location = hold("alice", seatId("A3")).andReturn().getResponse().getHeader("Location");

        mvc.perform(get(location).header(USER, "alice")).andExpect(status().isOk());
        mvc.perform(get(location).header(USER, "bob"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_FOUND"));
    }

    @Test
    void rejectsInvalidRequests() throws Exception {
        mvc.perform(post("/api/events/1/holds").header(USER, "alice")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"seatIds\":[]}"))
                .andExpect(status().isBadRequest());

        hold("alice", 1, 2, 3, 4, 5, 6, 7)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("HOLD_LIMIT_EXCEEDED"));

        hold("alice", 999_999)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SEAT_NOT_FOUND"));

        mvc.perform(post("/api/events/1/holds")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"seatIds\":[1]}"))
                .andExpect(status().isBadRequest()); // missing X-User-Id
    }

    @Test
    void ticketRushOnOneSeatHasExactlyOneWinner() throws Exception {
        long seat = seatId("J12");
        int users = 200;
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < users; i++) {
                String user = "fan-" + i;
                futures.add(executor.submit(() -> {
                    start.await();
                    try {
                        bookingService.holdSeats(EVENT, user, Set.of(seat));
                        succeeded.incrementAndGet();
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

        assertThat(succeeded).hasValue(1);
        assertThat(rejected).hasValue(users - 1);
    }

    private ResultActions hold(String userId, long... seatIds) throws Exception {
        String ids = String.join(",", java.util.Arrays.stream(seatIds).mapToObj(Long::toString).toList());
        return mvc.perform(post("/api/events/1/holds").header(USER, userId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"seatIds\":[" + ids + "]}"));
    }

    private SeatView.Availability availabilityOf(long seatId) {
        return bookingService.seatMap(EVENT).stream()
                .filter(seat -> seat.id() == seatId).findFirst().orElseThrow().availability();
    }

    private long seatId(String code) {
        return seatRepository.findAllByEventIdOrderByIdAsc(EVENT).stream()
                .filter(seat -> seat.getCode().equals(code)).findFirst().orElseThrow().getId();
    }
}
