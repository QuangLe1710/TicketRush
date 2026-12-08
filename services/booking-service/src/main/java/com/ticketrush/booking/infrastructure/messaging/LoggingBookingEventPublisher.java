package com.ticketrush.booking.infrastructure.messaging;

import com.ticketrush.booking.application.port.BookingEventPublisher;
import com.ticketrush.booking.domain.BookingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Phase 1 placeholder. Phase 2: replace with an outbox writer + Kafka relay
 * (see LEARNING-ROADMAP.md, Phase 2).
 */
@Component
class LoggingBookingEventPublisher implements BookingEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(LoggingBookingEventPublisher.class);

    @Override
    public void publish(BookingEvent event) {
        log.info("domain-event {} booking={} event={}", event.getClass().getSimpleName(), event.bookingId(),
                event.eventId());
    }
}
