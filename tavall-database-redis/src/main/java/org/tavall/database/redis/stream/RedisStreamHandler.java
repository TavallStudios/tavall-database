package org.tavall.database.redis.stream;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.tavall.database.redis.RedisProviderCalls;
import org.tavall.database.redis.connection.IJedisRedisConnectionHandler;
import org.tavall.database.redis.key.RedisKey;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.StreamEntryID;
import redis.clients.jedis.resps.StreamEntry;

/** Jedis implementation of typed Redis stream operations. */
public final class RedisStreamHandler implements IRedisStreamHandler {

    private final IJedisRedisConnectionHandler connectionHandler;

    public RedisStreamHandler(IJedisRedisConnectionHandler connectionHandler) {
        this.connectionHandler = Objects.requireNonNull(connectionHandler, "connectionHandler");
    }

    @Override
    public String append(RedisKey key, Map<String, String> fields) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(fields, "fields");
        if (fields.isEmpty()) {
            throw new IllegalArgumentException("stream entry fields must not be empty");
        }
        StreamEntryID id = RedisProviderCalls.call(() -> client().xadd(key.value(), StreamEntryID.NEW_ENTRY,
                Map.copyOf(fields)));
        return id == null ? null : id.toString();
    }

    @Override
    public List<RedisStreamEntry> range(RedisKey key, int maxCount) {
        Objects.requireNonNull(key, "key");
        List<StreamEntry> entries = maxCount > 0
                ? RedisProviderCalls.call(() -> client().xrange(key.value(), StreamEntryID.MINIMUM_ID,
                        StreamEntryID.MAXIMUM_ID, maxCount))
                : RedisProviderCalls.call(() -> client().xrange(key.value(), StreamEntryID.MINIMUM_ID,
                        StreamEntryID.MAXIMUM_ID));
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<RedisStreamEntry> result = new ArrayList<>(entries.size());
        for (StreamEntry entry : entries) {
            result.add(new RedisStreamEntry(entry.getID().toString(),
                    entry.getFields() == null ? Map.of() : entry.getFields()));
        }
        return List.copyOf(result);
    }

    private JedisPooled client() {
        return connectionHandler.requireClient();
    }
}
