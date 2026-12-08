package com.ticketrush.booking.web;

import com.ticketrush.booking.domain.BookingException;
import java.util.TreeSet;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Maps business errors to RFC 9457 "problem+json" responses. Each problem carries a stable
 * {@code code} that the frontend can switch on (messages may change, codes must not).
 * Framework errors (validation, missing header, bad JSON) are handled by the parent class.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(BookingException.class)
    ProblemDetail handleBookingException(BookingException ex) {
        // Exhaustive switch over a sealed hierarchy: no default branch needed (Java 21).
        ProblemDetail problem = switch (ex) {
            case BookingException.SeatUnavailable e -> {
                ProblemDetail p = problem(HttpStatus.CONFLICT, "SEAT_UNAVAILABLE", e);
                p.setProperty("seatIds", new TreeSet<>(e.seatIds()));
                yield p;
            }
            case BookingException.SeatNotFound e -> {
                ProblemDetail p = problem(HttpStatus.NOT_FOUND, "SEAT_NOT_FOUND", e);
                p.setProperty("seatIds", new TreeSet<>(e.seatIds()));
                yield p;
            }
            case BookingException.BookingNotFound e -> problem(HttpStatus.NOT_FOUND, "BOOKING_NOT_FOUND", e);
            case BookingException.InvalidState e -> problem(HttpStatus.CONFLICT, "INVALID_BOOKING_STATE", e);
            case BookingException.HoldExpired e -> problem(HttpStatus.GONE, "HOLD_EXPIRED", e);
            case BookingException.HoldLimitExceeded e -> problem(HttpStatus.BAD_REQUEST, "HOLD_LIMIT_EXCEEDED", e);
        };
        return problem;
    }

    private static ProblemDetail problem(HttpStatus status, String code, BookingException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setTitle(status.getReasonPhrase());
        problem.setProperty("code", code);
        return problem;
    }
}
