package com.ticketrush.booking.config;

import com.ticketrush.booking.application.port.SeatLockPort;
import com.ticketrush.booking.infrastructure.lock.InMemorySeatLockAdapter;
import com.ticketrush.booking.infrastructure.lock.RedisSeatLockAdapter;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
class AppConfig {

    /** Injecting a Clock (instead of calling Instant.now()) makes time-dependent logic testable. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Programmatic transactions: lets BookingService keep slow lock calls OUTSIDE the DB transaction. */
    @Bean
    TransactionOperations transactionOperations(PlatformTransactionManager transactionManager) {
        return new TransactionTemplate(transactionManager);
    }

    @Bean
    @ConditionalOnProperty(name = "ticketrush.lock.provider", havingValue = "in-memory", matchIfMissing = true)
    SeatLockPort inMemorySeatLock(Clock clock) {
        return new InMemorySeatLockAdapter(clock);
    }

    @Bean
    @ConditionalOnProperty(name = "ticketrush.lock.provider", havingValue = "redis")
    SeatLockPort redisSeatLock(StringRedisTemplate redisTemplate) {
        return new RedisSeatLockAdapter(redisTemplate);
    }
}
