package org.tavall.database.redis.stream;

import java.util.List;
import java.util.Map;
import org.tavall.database.redis.key.RedisKey;

/** Typed Redis stream operations over {@link RedisKey}. */
public interface IRedisStreamHandler {

    /** Appends an entry with a server-generated id and returns that id. */
    String append(RedisKey key, Map<String, String> fields);

    /** Reads stream entries in ascending id order; {@code maxCount <= 0} returns every entry. */
    List<RedisStreamEntry> range(RedisKey key, int maxCount);
}
