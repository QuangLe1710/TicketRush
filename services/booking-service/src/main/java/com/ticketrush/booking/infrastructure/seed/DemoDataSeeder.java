package com.ticketrush.booking.infrastructure.seed;

import com.ticketrush.booking.domain.Seat;
import com.ticketrush.booking.infrastructure.persistence.SeatRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Seeds one demo concert (event id 1): rows A–J × 12 seats = 120 seats.
 * Phase 4 moves events/seats ownership to event-catalog-service.
 */
@Component
@ConditionalOnProperty(name = "ticketrush.demo-data.enabled", havingValue = "true")
class DemoDataSeeder implements ApplicationRunner {

    static final long DEMO_EVENT_ID = 1L;
    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final SeatRepository seatRepository;

    DemoDataSeeder(SeatRepository seatRepository) {
        this.seatRepository = seatRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (seatRepository.countByEventId(DEMO_EVENT_ID) > 0) {
            return;
        }
        List<Seat> seats = new ArrayList<>();
        for (char row = 'A'; row <= 'J'; row++) {
            String section = row <= 'B' ? "VIP" : row <= 'F' ? "STANDARD" : "ECONOMY";
            BigDecimal price = switch (section) {
                case "VIP" -> new BigDecimal("3500000");
                case "STANDARD" -> new BigDecimal("1800000");
                default -> new BigDecimal("900000");
            };
            for (int number = 1; number <= 12; number++) {
                seats.add(new Seat(DEMO_EVENT_ID, "" + row + number, section, price));
            }
        }
        seatRepository.saveAll(seats);
        log.info("Seeded {} demo seats for event {}", seats.size(), DEMO_EVENT_ID);
    }
}
