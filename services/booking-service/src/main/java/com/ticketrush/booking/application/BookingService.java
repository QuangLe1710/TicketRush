package com.ticketrush.booking.application;

import static java.util.stream.Collectors.toCollection;

import com.ticketrush.booking.application.port.BookingEventPublisher;
import com.ticketrush.booking.application.port.SeatLockPort;
import com.ticketrush.booking.config.BookingProperties;
import com.ticketrush.booking.domain.Booking;
import com.ticketrush.booking.domain.BookingEvent;
import com.ticketrush.booking.domain.BookingException;
import com.ticketrush.booking.domain.BookingStatus;
import com.ticketrush.booking.domain.Seat;
import com.ticketrush.booking.infrastructure.persistence.BookingRepository;
import com.ticketrush.booking.infrastructure.persistence.SeatRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Booking use cases.
 *
 * <h2>Concurrency strategy: two layers of defence</h2>
 * <ol>
 *   <li><b>Seat lock (fast path)</b> – {@link SeatLockPort} holds seats for a few minutes without
 *       touching the database. Under a "ticket rush" thousands of users click the same seats;
 *       rejecting them in Redis / memory keeps the database out of the hot path.</li>
 *   <li><b>Optimistic locking (safety net)</b> – when the hold is confirmed, seats are marked SOLD
 *       inside a DB transaction guarded by {@code @Version}. Even if a lock was lost (TTL expired
 *       during a GC pause, Redis failover, a bug...), a seat can never be sold twice.</li>
 * </ol>
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private final SeatRepository seatRepository;
    private final BookingRepository bookingRepository;
    private final SeatLockPort seatLock;
    private final BookingEventPublisher eventPublisher;
    private final TransactionOperations transactions;
    private final BookingProperties properties;
    private final Clock clock;

    public BookingService(SeatRepository seatRepository, BookingRepository bookingRepository, SeatLockPort seatLock,
                          BookingEventPublisher eventPublisher, TransactionOperations transactions,
                          BookingProperties properties, Clock clock) {
        this.seatRepository = seatRepository;
        this.bookingRepository = bookingRepository;
        this.seatLock = seatLock;
        this.eventPublisher = eventPublisher;
        this.transactions = transactions;
        this.properties = properties;
        this.clock = clock;
    }

    public List<SeatView> seatMap(long eventId) {
        List<Seat> seats = seatRepository.findAllByEventIdOrderByIdAsc(eventId);
        List<Long> unsoldIds = seats.stream().filter(seat -> !seat.isSold()).map(Seat::getId).toList();
        Set<Long> held = seatLock.findLocked(eventId, unsoldIds);
        return seats.stream()
                .map(seat -> new SeatView(seat.getId(), seat.getCode(), seat.getSection(), seat.getPrice(),
                        seat.isSold() ? SeatView.Availability.SOLD
                                : held.contains(seat.getId()) ? SeatView.Availability.HELD
                                : SeatView.Availability.AVAILABLE))
                .toList();
    }

    public Booking holdSeats(long eventId, String userId, Set<Long> requestedSeatIds) {
        if (requestedSeatIds.isEmpty() || requestedSeatIds.size() > properties.maxSeatsPerHold()) {
            throw new BookingException.HoldLimitExceeded(requestedSeatIds.size(), properties.maxSeatsPerHold());
        }
        Set<Long> seatIds = new TreeSet<>(requestedSeatIds);
        UUID bookingId = UUID.randomUUID();
        String owner = bookingId.toString();

        // 1. Lock first, outside any DB transaction (never keep a DB connection busy while waiting on Redis).
        SeatLockPort.LockResult lock = seatLock.tryLockAll(eventId, seatIds, owner, properties.holdTtl());
        if (!lock.acquired()) {
            throw new BookingException.SeatUnavailable(lock.conflictingSeatIds());
        }

        try {
            // 2. Read seat state AFTER acquiring the lock. Confirmers release their locks only after the
            //    DB commit, so the state we read now cannot change underneath us while we hold the lock.
            List<Seat> seats = seatRepository.findAllByEventIdAndIdIn(eventId, seatIds);
            if (seats.size() != seatIds.size()) {
                Set<Long> missing = new TreeSet<>(seatIds);
                seats.forEach(seat -> missing.remove(seat.getId()));
                throw new BookingException.SeatNotFound(eventId, missing);
            }
            Set<Long> sold = seats.stream().filter(Seat::isSold).map(Seat::getId).collect(toCollection(TreeSet::new));
            if (!sold.isEmpty()) {
                throw new BookingException.SeatUnavailable(sold);
            }

            Instant now = clock.instant();
            Booking booking = bookingRepository.save(
                    Booking.hold(bookingId, eventId, userId, seats, now, properties.holdTtl()));
            eventPublisher.publish(new BookingEvent.Created(booking.getId(), eventId, userId, booking.getSeatIds(),
                    booking.getTotalAmount(), booking.getExpiresAt(), now));
            return booking;
        } catch (RuntimeException e) {
            // Compensation: never leave orphan locks behind when the hold fails half-way.
            seatLock.unlockAll(eventId, seatIds, owner);
            throw e;
        }
    }

    public Booking getBooking(UUID bookingId, String userId) {
        return loadOwnedBooking(bookingId, userId);
    }

    /**
     * Phase 1: called directly by the client to simulate "payment succeeded".
     * Phase 2: triggered by a PaymentSucceeded event from payment-service (Saga).
     */
    public Booking confirm(UUID bookingId, String userId) {
        Booking booking = loadOwnedBooking(bookingId, userId);
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            return booking; // idempotent: retries (HTTP or Kafka redelivery) must not fail
        }
        Instant now = clock.instant();
        boolean holdLost = !seatLock.isHeldByOwner(booking.getEventId(), booking.getSeatIds(), booking.lockOwner());
        if (booking.isExpiredAt(now) || (booking.getStatus() == BookingStatus.PENDING_PAYMENT && holdLost)) {
            expire(booking, now);
            throw new BookingException.HoldExpired(bookingId);
        }

        Booking confirmed;
        try {
            confirmed = transactions.execute(status -> {
                Booking fresh = bookingRepository.findById(bookingId)
                        .orElseThrow(() -> new BookingException.BookingNotFound(bookingId));
                fresh.confirm(now); // validates the state transition first (e.g. cancelled meanwhile)
                List<Seat> seats = seatRepository.findAllById(fresh.getSeatIds());
                seats.forEach(Seat::markSold);
                seatRepository.flush(); // surface version conflicts here instead of at commit time
                return fresh;
            });
        } catch (ConcurrencyFailureException e) {
            log.warn("Optimistic lock prevented a double sale for booking {} (seat lock was bypassed or lost)",
                    bookingId);
            throw new BookingException.SeatUnavailable(booking.getSeatIds());
        }

        // The DB is now the source of truth (seats are SOLD) – the temporary locks can go.
        seatLock.unlockAll(confirmed.getEventId(), confirmed.getSeatIds(), confirmed.lockOwner());
        eventPublisher.publish(new BookingEvent.Confirmed(confirmed.getId(), confirmed.getEventId(),
                confirmed.getUserId(), confirmed.getSeatIds(), now));
        return confirmed;
    }

    public Booking cancel(UUID bookingId, String userId) {
        Booking booking = loadOwnedBooking(bookingId, userId);
        Instant now = clock.instant();
        booking.cancel(now);
        Booking saved = bookingRepository.save(booking);
        seatLock.unlockAll(saved.getEventId(), saved.getSeatIds(), saved.lockOwner());
        eventPublisher.publish(new BookingEvent.Cancelled(saved.getId(), saved.getEventId(), saved.getSeatIds(), now));
        return saved;
    }

    /** Invoked by the scheduler. Returns how many bookings were expired in this run. */
    public int expireOverdue() {
        Instant now = clock.instant();
        List<Booking> overdue = bookingRepository.findByStatusAndExpiresAtBefore(
                BookingStatus.PENDING_PAYMENT, now, Limit.of(properties.expiryBatchSize()));
        int expired = 0;
        for (Booking booking : overdue) {
            try {
                expire(booking, now);
                expired++;
            } catch (ConcurrencyFailureException | BookingException.InvalidState e) {
                // The user confirmed / cancelled at the same moment – their action wins, nothing to do.
                log.debug("Skip expiring booking {}: {}", booking.getId(), e.getMessage());
            }
        }
        return expired;
    }

    private void expire(Booking booking, Instant now) {
        booking.expire(now);
        Booking saved = bookingRepository.save(booking);
        seatLock.unlockAll(saved.getEventId(), saved.getSeatIds(), saved.lockOwner());
        eventPublisher.publish(new BookingEvent.Expired(saved.getId(), saved.getEventId(), saved.getSeatIds(), now));
    }

    /** Another user's booking is reported as "not found" so that booking ids cannot be probed. */
    private Booking loadOwnedBooking(UUID bookingId, String userId) {
        return bookingRepository.findById(bookingId)
                .filter(booking -> booking.isOwnedBy(userId))
                .orElseThrow(() -> new BookingException.BookingNotFound(bookingId));
    }
}
