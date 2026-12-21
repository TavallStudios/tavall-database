package org.tavall.database.redis.set;

import java.util.Set;
import org.tavall.database.redis.key.RedisKey;

/** Typed Redis set operations over {@link RedisKey}. */
public interface IRedisSetHandler {

    void add(RedisKey key, String... members);

    boolean remove(RedisKey key, String... members);

    Set<String> members(RedisKey key);

    boolean isMember(RedisKey key, String member);
}
