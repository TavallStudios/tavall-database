package org.tavall.database.redis.hash;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.tavall.database.redis.key.RedisKey;

/**
 * Typed Redis hash operations over {@link RedisKey}. Consumers never reach a concrete client type; hash field
 * layout and payload schemas remain with the domain owner.
 */
public interface IRedisHashHandler {

    Optional<String> get(RedisKey key, String field);

    Map<String, String> getAll(RedisKey key);

    List<String> values(RedisKey key);

    boolean exists(RedisKey key, String field);

    void set(RedisKey key, String field, String value);

    void setAll(RedisKey key, Map<String, String> fields);

    boolean setIfAbsent(RedisKey key, String field, String value);

    boolean delete(RedisKey key, String field);
}
