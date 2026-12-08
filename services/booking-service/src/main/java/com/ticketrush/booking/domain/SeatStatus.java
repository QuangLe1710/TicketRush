package com.ticketrush.booking.domain;

/**
 * Persistent seat state. "Held" is intentionally NOT a database state: holds are short-lived
 * and live in the lock store (Redis / in-memory) so that the hot path never writes to the DB.
 */
public enum SeatStatus {
    AVAILABLE,
    SOLD
}
