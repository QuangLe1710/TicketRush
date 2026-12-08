package com.ticketrush.booking.application.port;

import com.ticketrush.booking.domain.BookingEvent;

/**
 * Outbound port for domain events.
 * <p>
 * Phase 1: {@code LoggingBookingEventPublisher} just logs.
 * Phase 2 exercise: implement a Kafka adapter behind a Transactional Outbox so that
 * "save booking" and "publish event" can never get out of sync (the dual-write problem).
 */
public interface BookingEventPublisher {

    void publish(BookingEvent event);
}
