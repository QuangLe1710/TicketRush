package com.ticketrush.booking.infrastructure.persistence;

import com.ticketrush.booking.domain.Seat;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findAllByEventIdAndIdIn(long eventId, Collection<Long> ids);

    List<Seat> findAllByEventIdOrderByIdAsc(long eventId);

    long countByEventId(long eventId);
}
