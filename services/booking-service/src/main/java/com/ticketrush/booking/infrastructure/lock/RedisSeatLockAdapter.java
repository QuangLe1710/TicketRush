package com.ticketrush.booking.infrastructure.lock;

import static java.util.stream.Collectors.toCollection;

import com.ticketrush.booking.application.port.SeatLockPort;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Distributed seat lock shared by every booking-service instance.
 *
 * <ul>
 *   <li>One key per seat: {@code ticketrush:seat-lock:{event-42}:1001 = <bookingId>} with a TTL,
 *       so abandoned holds disappear on their own.</li>
 *   <li>Acquire / release run as Lua scripts: Redis executes a script atomically, so
 *       "check every seat, then lock every seat" cannot interleave with another request.</li>
 *   <li>The value is the owner token, and release only deletes keys whose value matches –
 *       a slow client can never release a hold that already passed to someone else.</li>
 *   <li>The {@code {event-42}} hash tag puts all keys of one event in the same Redis Cluster slot,
 *       which multi-key scripts require.</li>
 * </ul>
 *
 * Requires a running Redis (see docker-compose.yml, profile "docker").
 */
public class RedisSeatLockAdapter implements SeatLockPort {

    /** KEYS = seat keys, ARGV[1] = owner, ARGV[2] = ttl millis. Returns 1-based indexes of conflicting keys. */
    private static final String ACQUIRE_LUA = """
            local conflicts = {}
            for i, key in ipairs(KEYS) do
              local holder = redis.call('GET', key)
              if holder and holder ~= ARGV[1] then
                table.insert(conflicts, i)
              end
            end
            if #conflicts == 0 then
              for _, key in ipairs(KEYS) do
                redis.call('SET', key, ARGV[1], 'PX', ARGV[2])
              end
            end
            return conflicts
            """;

    /** KEYS = seat keys, ARGV[1] = owner. Deletes only the keys still owned by ARGV[1]. */
    private static final String RELEASE_LUA = """
            local released = 0
            for _, key in ipairs(KEYS) do
              if redis.call('GET', key) == ARGV[1] then
                redis.call('DEL', key)
                released = released + 1
              end
            end
            return released
            """;

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final RedisScript<List<Long>> ACQUIRE = (RedisScript) new DefaultRedisScript<>(ACQUIRE_LUA, List.class);
    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>(RELEASE_LUA, Long.class);

    private final StringRedisTemplate redis;

    public RedisSeatLockAdapter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public LockResult tryLockAll(long eventId, Collection<Long> seatIds, String owner, Duration ttl) {
        List<Long> ordered = seatIds.stream().distinct().sorted().toList();
        List<Long> conflictIndexes = redis.execute(ACQUIRE, keys(eventId, ordered), owner,
                String.valueOf(ttl.toMillis()));
        if (conflictIndexes == null || conflictIndexes.isEmpty()) {
            return LockResult.success();
        }
        Set<Long> conflicts = conflictIndexes.stream()
                .map(index -> ordered.get(index.intValue() - 1)) // Lua arrays are 1-based
                .collect(toCollection(TreeSet::new));
        return LockResult.conflict(conflicts);
    }

    @Override
    public boolean isHeldByOwner(long eventId, Collection<Long> seatIds, String owner) {
        if (seatIds.isEmpty()) {
            return true;
        }
        List<String> holders = redis.opsForValue().multiGet(keys(eventId, seatIds));
        return holders != null && holders.stream().allMatch(owner::equals);
    }

    @Override
    public void unlockAll(long eventId, Collection<Long> seatIds, String owner) {
        if (!seatIds.isEmpty()) {
            redis.execute(RELEASE, keys(eventId, seatIds), owner);
        }
    }

    @Override
    public Set<Long> findLocked(long eventId, Collection<Long> seatIds) {
        if (seatIds.isEmpty()) {
            return Set.of();
        }
        List<Long> ordered = new ArrayList<>(seatIds);
        List<String> holders = redis.opsForValue().multiGet(keys(eventId, ordered));
        Set<Long> locked = new TreeSet<>();
        for (int i = 0; holders != null && i < ordered.size(); i++) {
            if (Objects.nonNull(holders.get(i))) {
                locked.add(ordered.get(i));
            }
        }
        return locked;
    }

    static String key(long eventId, long seatId) {
        return "ticketrush:seat-lock:{event-" + eventId + "}:" + seatId;
    }

    private static List<String> keys(long eventId, Collection<Long> seatIds) {
        return seatIds.stream().map(seatId -> key(eventId, seatId)).toList();
    }
}
