package com.ticketrush.booking.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Domain events emitted by the booking aggregate. In Phase 2 these become Kafka messages
 * (topic "booking-events", key = eventId so that all bookings of one show stay ordered
 * inside a single partition).
 */
public sealed interface BookingEvent {

    UUID bookingId();

    long eventId();

    Instant occurredAt();

    record Created(UUID bookingId, long eventId, String userId, Set<Long> seatIds,
                   BigDecimal totalAmount, Instant expiresAt, Instant occurredAt) implements BookingEvent {
    }

    record Confirmed(UUID bookingId, long eventId, String userId, Set<Long> seatIds,
                     Instant occurredAt) implements BookingEvent {
    }

    record Cancelled(UUID bookingId, long eventId, Set<Long> seatIds, Instant occurredAt) implements BookingEvent {
    }

    record Expired(UUID bookingId, long eventId, Set<Long> seatIds, Instant occurredAt) implements BookingEvent {
    }
}
