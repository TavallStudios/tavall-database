package org.tavall.database.redis.set;

import java.util.Objects;
import java.util.Set;
import org.tavall.database.redis.RedisProviderCalls;
import org.tavall.database.redis.connection.IJedisRedisConnectionHandler;
import org.tavall.database.redis.key.RedisKey;
import redis.clients.jedis.JedisPooled;

/** Jedis implementation of typed Redis set operations. */
public final class RedisSetHandler implements IRedisSetHandler {

    private final IJedisRedisConnectionHandler connectionHandler;

    public RedisSetHandler(IJedisRedisConnectionHandler connectionHandler) {
        this.connectionHandler = Objects.requireNonNull(connectionHandler, "connectionHandler");
    }

    @Override
    public void add(RedisKey key, String... members) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(members, "members");
        if (members.length == 0) {
            return;
        }
        RedisProviderCalls.call(() -> client().sadd(key.value(), members));
    }

    @Override
    public boolean remove(RedisKey key, String... members) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(members, "members");
        if (members.length == 0) {
            return false;
        }
        return RedisProviderCalls.call(() -> client().srem(key.value(), members)) > 0L;
    }

    @Override
    public Set<String> members(RedisKey key) {
        Objects.requireNonNull(key, "key");
        Set<String> members = RedisProviderCalls.call(() -> client().smembers(key.value()));
        return members == null ? Set.of() : Set.copyOf(members);
    }

    @Override
    public boolean isMember(RedisKey key, String member) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(member, "member");
        return RedisProviderCalls.call(() -> client().sismember(key.value(), member));
    }

    private JedisPooled client() {
        return connectionHandler.requireClient();
    }
}
