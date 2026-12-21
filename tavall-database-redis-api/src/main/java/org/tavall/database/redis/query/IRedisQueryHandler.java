package org.tavall.database.redis.query;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.tavall.database.core.query.IDatabaseQueryHandler;
import org.tavall.database.redis.key.RedisKey;

/**
 * Typed Redis string operations.
 *
 * <p>Expiry durations must be at least one millisecond; Redis expiry has millisecond resolution. Keys owned by
 * {@code IRedisLeaseHandler} or {@code IRedisVersionedRecordHandler} must not be written through these generic
 * operations: they bypass the lease token and record fence checks. Keep those key families separate.</p>
 *
 * <p>The inherited SQL-shaped {@link IDatabaseQueryHandler} methods remain only for {@code IDatabase}
 * compatibility; Redis providers report them as unsupported. New consumers use the typed methods below.</p>
 */
public interface IRedisQueryHandler extends IDatabaseQueryHandler {

    Optional<String> get(RedisKey key);

    /** Stores a value without expiry, replacing any existing value and expiry. */
    void set(RedisKey key, String value);

    /** Stores a value that expires after {@code timeToLive} (at least one millisecond). */
    void set(RedisKey key, String value, Duration timeToLive);

    /** Stores the value only when the key is absent. Returns {@code true} when this call created it. */
    boolean setIfAbsent(RedisKey key, String value, Duration timeToLive);

    /** Returns {@code true} when a key was removed. */
    boolean delete(RedisKey key);

    /** Applies an expiry of at least one millisecond to an existing key. Returns {@code false} when absent. */
    boolean expire(RedisKey key, Duration timeToLive);

    /** Remaining expiry; empty when the key is absent or has no expiry. */
    Optional<Duration> timeToLive(RedisKey key);

    /** Atomically reads and removes a string key; empty when absent. */
    default Optional<String> getAndDelete(RedisKey key) {
        throw new UnsupportedOperationException("Redis provider does not support get-and-delete");
    }

    /** Stores a value without expiry only when the key is absent. */
    default boolean setIfAbsent(RedisKey key, String value) {
        throw new UnsupportedOperationException("Redis provider does not support permanent set-if-absent");
    }

    /** Atomically increments a numeric string key and returns the new value. */
    default long increment(RedisKey key) {
        throw new UnsupportedOperationException("Redis provider does not support increment");
    }

    /** Scans keys matching the supplied pattern (for example {@code tavall-cloud:namespace:*}). */
    default List<RedisKey> scan(RedisKey pattern) {
        throw new UnsupportedOperationException("Redis provider does not support key scan");
    }
}
