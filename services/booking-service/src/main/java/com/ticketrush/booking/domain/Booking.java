package com.ticketrush.booking.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Aggregate root of the booking context. State changes only go through intention-revealing
 * methods (confirm / cancel / expire) that enforce {@link BookingStatus#canTransitionTo}.
 */
@Entity
@Table(name = "bookings")
public class Booking {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false)
    private long eventId;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BookingStatus status;

    @Column(name = "total_amount", nullable = false, precision = 14)
    private BigDecimal totalAmount;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "booking_seats", joinColumns = @JoinColumn(name = "booking_id"))
    @Column(name = "seat_id", nullable = false)
    private Set<Long> seatIds = new HashSet<>();

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Wrapper type on purpose: null version tells Spring Data the entity is new (persist, not merge). */
    @Version
    private Long version;

    protected Booking() {
        // for JPA
    }

    public static Booking hold(UUID id, long eventId, String userId, List<Seat> seats, Instant now, Duration ttl) {
        if (seats.isEmpty()) {
            throw new IllegalArgumentException("A booking needs at least one seat");
        }
        Booking booking = new Booking();
        booking.id = id;
        booking.eventId = eventId;
        booking.userId = userId;
        booking.status = BookingStatus.PENDING_PAYMENT;
        booking.totalAmount = seats.stream().map(Seat::getPrice).reduce(BigDecimal.ZERO, BigDecimal::add);
        seats.forEach(seat -> booking.seatIds.add(seat.getId()));
        booking.createdAt = now;
        booking.updatedAt = now;
        booking.expiresAt = now.plus(ttl);
        return booking;
    }

    public void confirm(Instant now) {
        transitionTo(BookingStatus.CONFIRMED, now);
    }

    public void cancel(Instant now) {
        transitionTo(BookingStatus.CANCELLED, now);
    }

    public void expire(Instant now) {
        transitionTo(BookingStatus.EXPIRED, now);
    }

    public boolean isExpiredAt(Instant now) {
        return status == BookingStatus.PENDING_PAYMENT && !now.isBefore(expiresAt);
    }

    public boolean isOwnedBy(String candidateUserId) {
        return userId.equals(candidateUserId);
    }

    /** The token written into each seat lock, so only this booking can release / verify them. */
    public String lockOwner() {
        return id.toString();
    }

    private void transitionTo(BookingStatus target, Instant now) {
        if (!status.canTransitionTo(target)) {
            throw new BookingException.InvalidState(id, status, target);
        }
        this.status = target;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public long getEventId() {
        return eventId;
    }

    public String getUserId() {
        return userId;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public Set<Long> getSeatIds() {
        return Collections.unmodifiableSet(seatIds);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
