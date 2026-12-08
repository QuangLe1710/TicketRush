package com.ticketrush.booking.domain;

/**
 * Booking lifecycle as an explicit state machine.
 *
 * <pre>
 *                  ┌──────────► CONFIRMED
 * PENDING_PAYMENT ─┼──────────► CANCELLED
 *                  └──────────► EXPIRED
 * </pre>
 *
 * Phase 2 exercise: add PAYMENT_FAILED / REFUNDED when the payment saga is introduced.
 */
public enum BookingStatus {
    PENDING_PAYMENT,
    CONFIRMED,
    CANCELLED,
    EXPIRED;

    public boolean canTransitionTo(BookingStatus target) {
        return switch (this) {
            case PENDING_PAYMENT -> target == CONFIRMED || target == CANCELLED || target == EXPIRED;
            case CONFIRMED, CANCELLED, EXPIRED -> false;
        };
    }
}
