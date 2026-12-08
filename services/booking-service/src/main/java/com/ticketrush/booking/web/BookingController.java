package com.ticketrush.booking.web;

import com.ticketrush.booking.application.BookingService;
import com.ticketrush.booking.application.SeatView;
import com.ticketrush.booking.domain.Booking;
import com.ticketrush.booking.domain.BookingStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API of the booking service.
 * <p>
 * {@value #USER_HEADER}: Phase 1 trusts this header for simplicity. Phase 3 puts an API Gateway in
 * front that validates the JWT and sets the header itself – the service is then never exposed
 * directly to the internet.
 */
@RestController
@RequestMapping("/api")
class BookingController {

    static final String USER_HEADER = "X-User-Id";

    private final BookingService bookingService;

    BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @GetMapping("/events/{eventId}/seats")
    List<SeatView> seatMap(@PathVariable long eventId) {
        return bookingService.seatMap(eventId);
    }

    @PostMapping("/events/{eventId}/holds")
    ResponseEntity<BookingResponse> hold(@PathVariable long eventId,
                                         @RequestHeader(USER_HEADER) String userId,
                                         @Valid @RequestBody HoldSeatsRequest request) {
        Booking booking = bookingService.holdSeats(eventId, userId, request.seatIds());
        return ResponseEntity.created(URI.create("/api/bookings/" + booking.getId()))
                .body(BookingResponse.from(booking));
    }

    @GetMapping("/bookings/{bookingId}")
    BookingResponse get(@PathVariable UUID bookingId, @RequestHeader(USER_HEADER) String userId) {
        return BookingResponse.from(bookingService.getBooking(bookingId, userId));
    }

    @PostMapping("/bookings/{bookingId}/confirm")
    BookingResponse confirm(@PathVariable UUID bookingId, @RequestHeader(USER_HEADER) String userId) {
        return BookingResponse.from(bookingService.confirm(bookingId, userId));
    }

    @PostMapping("/bookings/{bookingId}/cancel")
    BookingResponse cancel(@PathVariable UUID bookingId, @RequestHeader(USER_HEADER) String userId) {
        return BookingResponse.from(bookingService.cancel(bookingId, userId));
    }

    record HoldSeatsRequest(@NotEmpty Set<@NotNull @Positive Long> seatIds) {
    }

    record BookingResponse(UUID id, long eventId, BookingStatus status, SortedSet<Long> seatIds,
                           BigDecimal totalAmount, Instant expiresAt) {

        static BookingResponse from(Booking booking) {
            return new BookingResponse(booking.getId(), booking.getEventId(), booking.getStatus(),
                    new TreeSet<>(booking.getSeatIds()), booking.getTotalAmount(), booking.getExpiresAt());
        }
    }
}
