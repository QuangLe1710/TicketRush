package com.ticketrush.booking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ticketrush.booking.application.port.BookingEventPublisher;
import com.ticketrush.booking.application.port.SeatLockPort;
import com.ticketrush.booking.application.port.SeatLockPort.LockResult;
import com.ticketrush.booking.config.BookingProperties;
import com.ticketrush.booking.domain.Booking;
import com.ticketrush.booking.domain.BookingEvent;
import com.ticketrush.booking.domain.BookingException;
import com.ticketrush.booking.domain.BookingStatus;
import com.ticketrush.booking.domain.Seat;
import com.ticketrush.booking.infrastructure.persistence.BookingRepository;
import com.ticketrush.booking.infrastructure.persistence.SeatRepository;
import com.ticketrush.booking.support.MutableClock;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

/** Pure unit tests: no Spring context, every collaborator is a Mockito mock. Runs in milliseconds. */
@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

    private static final long EVENT = 1L;
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    @Mock
    private SeatRepository seatRepository;
    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private SeatLockPort seatLock;
    @Mock
    private BookingEventPublisher eventPublisher;

    private final MutableClock clock = new MutableClock(NOW);
    private BookingService service;

    @BeforeEach
    void setUp() {
        service = new BookingService(seatRepository, bookingRepository, seatLock, eventPublisher,
                TransactionOperations.withoutTransaction(), new BookingProperties(TTL, 6, 100), clock);
    }

    @Test
    void holdFailsFastWithoutTouchingTheDatabaseWhenSeatIsHeldByAnotherUser() {
        when(seatLock.tryLockAll(eq(EVENT), any(), anyString(), eq(TTL))).thenReturn(LockResult.conflict(Set.of(1L)));

        assertThatThrownBy(() -> service.holdSeats(EVENT, "bob", Set.of(1L, 2L)))
                .isInstanceOfSatisfying(BookingException.SeatUnavailable.class,
                        e -> assertThat(e.seatIds()).containsExactly(1L));
        verifyNoInteractions(seatRepository, bookingRepository, eventPublisher);
    }

    @Test
    void holdReleasesItsLocksWhenOneSeatIsAlreadySold() {
        Seat sold = seat(1L, "A1", "100");
        sold.markSold();
        when(seatLock.tryLockAll(eq(EVENT), any(), anyString(), eq(TTL))).thenReturn(LockResult.success());
        when(seatRepository.findAllByEventIdAndIdIn(eq(EVENT), any())).thenReturn(List.of(sold, seat(2L, "A2", "100")));

        assertThatThrownBy(() -> service.holdSeats(EVENT, "bob", Set.of(1L, 2L)))
                .isInstanceOf(BookingException.SeatUnavailable.class);
        verify(seatLock).unlockAll(eq(EVENT), eq(Set.of(1L, 2L)), anyString());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void holdRejectsMoreSeatsThanAllowed() {
        assertThatThrownBy(() -> service.holdSeats(EVENT, "bob", Set.of(1L, 2L, 3L, 4L, 5L, 6L, 7L)))
                .isInstanceOf(BookingException.HoldLimitExceeded.class);
        verifyNoInteractions(seatLock);
    }

    @Test
    void holdCreatesPendingBookingWithTotalPriceAndExpiry() {
        when(seatLock.tryLockAll(eq(EVENT), any(), anyString(), eq(TTL))).thenReturn(LockResult.success());
        when(seatRepository.findAllByEventIdAndIdIn(eq(EVENT), any()))
                .thenReturn(List.of(seat(1L, "A1", "1500000"), seat(2L, "A2", "2000000")));
        when(bookingRepository.save(any())).then(returnsFirstArg());

        Booking booking = service.holdSeats(EVENT, "alice", Set.of(1L, 2L));

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(booking.getTotalAmount()).isEqualByComparingTo("3500000");
        assertThat(booking.getExpiresAt()).isEqualTo(NOW.plus(TTL));
        verify(eventPublisher).publish(any(BookingEvent.Created.class));
    }

    @Test
    void confirmExpiresTheBookingWhenItsHoldWasLost() {
        Booking booking = pendingBooking("alice");
        when(bookingRepository.findById(booking.getId())).thenReturn(Optional.of(booking));
        when(seatLock.isHeldByOwner(EVENT, booking.getSeatIds(), booking.lockOwner())).thenReturn(false);
        when(bookingRepository.save(booking)).thenReturn(booking);

        assertThatThrownBy(() -> service.confirm(booking.getId(), "alice"))
                .isInstanceOf(BookingException.HoldExpired.class);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.EXPIRED);
        verify(seatRepository, never()).findAllById(any());
    }

    @Test
    void confirmIsIdempotent() {
        Booking booking = pendingBooking("alice");
        booking.confirm(NOW);
        when(bookingRepository.findById(booking.getId())).thenReturn(Optional.of(booking));

        assertThat(service.confirm(booking.getId(), "alice").getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verifyNoInteractions(seatLock, eventPublisher);
    }

    @Test
    void someoneElsesBookingLooksLikeItDoesNotExist() {
        Booking booking = pendingBooking("alice");
        when(bookingRepository.findById(booking.getId())).thenReturn(Optional.of(booking));

        assertThatThrownBy(() -> service.cancel(booking.getId(), "bob"))
                .isInstanceOf(BookingException.BookingNotFound.class);
    }

    @Test
    void expiryJobSkipsBookingsThatWereConfirmedConcurrently() {
        Booking unpaid = pendingBooking("alice");
        Booking confirmedMeanwhile = pendingBooking("bob");
        clock.advance(TTL.plusSeconds(1));
        when(bookingRepository.findByStatusAndExpiresAtBefore(eq(BookingStatus.PENDING_PAYMENT), eq(clock.instant()), any()))
                .thenReturn(List.of(unpaid, confirmedMeanwhile));
        when(bookingRepository.save(unpaid)).thenReturn(unpaid);
        when(bookingRepository.save(confirmedMeanwhile))
                .thenThrow(new OptimisticLockingFailureException("version changed"));

        assertThat(service.expireOverdue()).isEqualTo(1);
        verify(seatLock).unlockAll(EVENT, unpaid.getSeatIds(), unpaid.lockOwner());
        verify(seatLock, never()).unlockAll(EVENT, confirmedMeanwhile.getSeatIds(), confirmedMeanwhile.lockOwner());
    }

    private Booking pendingBooking(String userId) {
        return Booking.hold(UUID.randomUUID(), EVENT, userId, List.of(seat(1L, "A1", "100")), NOW, TTL);
    }

    private static Seat seat(long id, String code, String price) {
        Seat seat = new Seat(EVENT, code, "VIP", new BigDecimal(price));
        ReflectionTestUtils.setField(seat, "id", id); // normally assigned by the database
        return seat;
    }
}
