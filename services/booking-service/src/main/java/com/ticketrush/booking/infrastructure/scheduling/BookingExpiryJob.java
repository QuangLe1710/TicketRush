package com.ticketrush.booking.infrastructure.scheduling;

import com.ticketrush.booking.application.BookingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Expires holds that were never paid. Seat locks expire by TTL on their own; this job moves the
 * booking row to EXPIRED and emits the event.
 * <p>
 * Exercise (Phase 6): with 2+ instances this job runs on every instance. Add ShedLock (or a
 * {@code SELECT ... FOR UPDATE SKIP LOCKED} batch) so that each booking is processed once.
 */
@Component
@ConditionalOnProperty(name = "ticketrush.expiry-job.enabled", havingValue = "true", matchIfMissing = true)
class BookingExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(BookingExpiryJob.class);

    private final BookingService bookingService;

    BookingExpiryJob(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @Scheduled(fixedDelayString = "${ticketrush.expiry-job.interval:PT30S}")
    void expireOverdueBookings() {
        int expired = bookingService.expireOverdue();
        if (expired > 0) {
            log.info("Expired {} unpaid bookings", expired);
        }
    }
}
