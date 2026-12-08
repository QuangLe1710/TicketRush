package com.ticketrush.booking.application;

import java.math.BigDecimal;

/** Read model for the seat map: DB state (AVAILABLE / SOLD) merged with live holds. */
public record SeatView(long id, String code, String section, BigDecimal price, Availability availability) {

    public enum Availability {
        AVAILABLE,
        HELD,
        SOLD
    }
}
