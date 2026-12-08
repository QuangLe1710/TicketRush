package com.ticketrush.booking.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.util.Set;

@Entity
@Table(name = "seats")
public class Seat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false)
    private long eventId;

    @Column(nullable = false, length = 10)
    private String code;

    @Column(nullable = false, length = 20)
    private String section;

    @Column(nullable = false, precision = 12)
    private BigDecimal price;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SeatStatus status;

    /**
     * Optimistic locking: Hibernate adds "WHERE version = ?" to every UPDATE.
     * If two transactions try to sell the same seat, only the first commit wins;
     * the second gets an OptimisticLockingFailureException instead of silently double-selling.
     */
    @Version
    private Long version;

    protected Seat() {
        // for JPA
    }

    public Seat(long eventId, String code, String section, BigDecimal price) {
        this.eventId = eventId;
        this.code = code;
        this.section = section;
        this.price = price;
        this.status = SeatStatus.AVAILABLE;
    }

    public void markSold() {
        if (isSold()) {
            throw new BookingException.SeatUnavailable(Set.of(id));
        }
        this.status = SeatStatus.SOLD;
    }

    public boolean isSold() {
        return status == SeatStatus.SOLD;
    }

    public Long getId() {
        return id;
    }

    public long getEventId() {
        return eventId;
    }

    public String getCode() {
        return code;
    }

    public String getSection() {
        return section;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public SeatStatus getStatus() {
        return status;
    }
}
