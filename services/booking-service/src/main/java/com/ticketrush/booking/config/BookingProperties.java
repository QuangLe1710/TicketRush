package com.ticketrush.booking.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Type-safe binding of {@code ticketrush.booking.*} (immutable record, no setters). */
@ConfigurationProperties("ticketrush.booking")
public record BookingProperties(
        @DefaultValue("PT5M") Duration holdTtl,
        @DefaultValue("6") int maxSeatsPerHold,
        @DefaultValue("100") int expiryBatchSize) {
}
