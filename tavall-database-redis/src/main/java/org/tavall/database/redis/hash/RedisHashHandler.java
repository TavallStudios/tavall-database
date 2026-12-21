package org.tavall.database.redis.hash;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.tavall.database.redis.RedisProviderCalls;
import org.tavall.database.redis.connection.IJedisRedisConnectionHandler;
import org.tavall.database.redis.key.RedisKey;
import redis.clients.jedis.JedisPooled;

/** Jedis implementation of typed Redis hash operations. */
public final class RedisHashHandler implements IRedisHashHandler {

    private final IJedisRedisConnectionHandler connectionHandler;

    public RedisHashHandler(IJedisRedisConnectionHandler connectionHandler) {
        this.connectionHandler = Objects.requireNonNull(connectionHandler, "connectionHandler");
    }

    @Override
    public Optional<String> get(RedisKey key, String field) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(field, "field");
        return Optional.ofNullable(RedisProviderCalls.call(() -> client().hget(key.value(), field)));
    }

    @Override
    public Map<String, String> getAll(RedisKey key) {
        Objects.requireNonNull(key, "key");
        Map<String, String> values = RedisProviderCalls.call(() -> client().hgetAll(key.value()));
        return values == null ? Map.of() : Map.copyOf(values);
    }

    @Override
    public List<String> values(RedisKey key) {
        Objects.requireNonNull(key, "key");
        List<String> values = RedisProviderCalls.call(() -> client().hvals(key.value()));
        return values == null ? List.of() : List.copyOf(values);
    }

    @Override
    public boolean exists(RedisKey key, String field) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(field, "field");
        return RedisProviderCalls.call(() -> client().hexists(key.value(), field));
    }

    @Override
    public void set(RedisKey key, String field, String value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(value, "value");
        RedisProviderCalls.call(() -> client().hset(key.value(), field, value));
    }

    @Override
    public void setAll(RedisKey key, Map<String, String> fields) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(fields, "fields");
        if (fields.isEmpty()) {
            return;
        }
        RedisProviderCalls.call(() -> client().hset(key.value(), Map.copyOf(fields)));
    }

    @Override
    public boolean setIfAbsent(RedisKey key, String field, String value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(value, "value");
        return RedisProviderCalls.call(() -> client().hsetnx(key.value(), field, value)) == 1L;
    }

    @Override
    public boolean delete(RedisKey key, String field) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(field, "field");
        return RedisProviderCalls.call(() -> client().hdel(key.value(), field)) > 0L;
    }

    private JedisPooled client() {
        return connectionHandler.requireClient();
    }
}
