package org.tavall.database.redis.stream;

import java.util.Map;
import java.util.Objects;

/** One entry read from a Redis stream: its server-assigned id and field map. */
public record RedisStreamEntry(String id, Map<String, String> fields) {

    public RedisStreamEntry {
        Objects.requireNonNull(id, "id");
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }
}
