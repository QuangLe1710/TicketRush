package com.ticketrush.booking.domain;

import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Sealed hierarchy of business errors. Because the hierarchy is sealed, the web layer can map
 * it with an exhaustive pattern-matching {@code switch}: adding a new error type without
 * mapping it to an HTTP status becomes a compile error instead of a production 500.
 */
public abstract sealed class BookingException extends RuntimeException {

    protected BookingException(String message) {
        super(message);
    }

    public static final class SeatUnavailable extends BookingException {
        private final Set<Long> seatIds;

        public SeatUnavailable(Set<Long> seatIds) {
            super("Seats are no longer available: " + new TreeSet<>(seatIds));
            this.seatIds = Set.copyOf(seatIds);
        }

        public Set<Long> seatIds() {
            return seatIds;
        }
    }

    public static final class SeatNotFound extends BookingException {
        private final Set<Long> seatIds;

        public SeatNotFound(long eventId, Set<Long> seatIds) {
            super("Seats " + new TreeSet<>(seatIds) + " do not exist for event " + eventId);
            this.seatIds = Set.copyOf(seatIds);
        }

        public Set<Long> seatIds() {
            return seatIds;
        }
    }

    public static final class BookingNotFound extends BookingException {
        public BookingNotFound(UUID bookingId) {
            super("Booking " + bookingId + " not found");
        }
    }

    public static final class InvalidState extends BookingException {
        public InvalidState(UUID bookingId, BookingStatus from, BookingStatus to) {
            super("Booking " + bookingId + " cannot move from " + from + " to " + to);
        }
    }

    public static final class HoldExpired extends BookingException {
        public HoldExpired(UUID bookingId) {
            super("The seat hold of booking " + bookingId + " has expired");
        }
    }

    public static final class HoldLimitExceeded extends BookingException {
        public HoldLimitExceeded(int requested, int max) {
            super("A hold must contain between 1 and " + max + " seats, got " + requested);
        }
    }
}
