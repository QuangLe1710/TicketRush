package com.ticketrush.booking.infrastructure.persistence;

import com.ticketrush.booking.domain.Booking;
import com.ticketrush.booking.domain.BookingStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    /** Backed by index idx_bookings_status_expires_at (see V1__init.sql). */
    List<Booking> findByStatusAndExpiresAtBefore(BookingStatus status, Instant cutoff, Limit limit);
}
