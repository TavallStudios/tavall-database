package org.tavall.database.redis.script;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.tavall.database.redis.RedisProviderCalls;
import org.tavall.database.redis.connection.IJedisRedisConnectionHandler;
import org.tavall.database.redis.key.RedisKey;
import redis.clients.jedis.JedisPooled;

/** Jedis implementation of domain-owned atomic Lua script execution. */
public final class RedisScriptHandler implements IRedisScriptHandler {

    private final IJedisRedisConnectionHandler connectionHandler;

    public RedisScriptHandler(IJedisRedisConnectionHandler connectionHandler) {
        this.connectionHandler = Objects.requireNonNull(connectionHandler, "connectionHandler");
    }

    @Override
    public Object eval(String script, List<RedisKey> keys, List<String> arguments) {
        Objects.requireNonNull(script, "script");
        if (script.isBlank()) {
            throw new IllegalArgumentException("script must not be blank");
        }
        List<String> keyNames = keys == null ? List.of() : keys.stream().map(RedisKey::value).toList();
        List<String> args = arguments == null ? List.of() : List.copyOf(arguments);
        Object reply = RedisProviderCalls.call(() -> client().eval(script, keyNames, args));
        return normalize(reply);
    }

    private Object normalize(Object reply) {
        if (reply instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        if (reply instanceof Map<?, ?> map) {
            java.util.LinkedHashMap<String, Object> normalized = new java.util.LinkedHashMap<>();
            map.forEach((key, value) -> normalized.put(String.valueOf(normalize(key)), normalize(value)));
            return normalized;
        }
        if (reply instanceof List<?> list) {
            List<Object> normalized = new ArrayList<>(list.size());
            for (Object item : list) {
                normalized.add(normalize(item));
            }
            return List.copyOf(normalized);
        }
        return reply;
    }

    private JedisPooled client() {
        return connectionHandler.requireClient();
    }
}
