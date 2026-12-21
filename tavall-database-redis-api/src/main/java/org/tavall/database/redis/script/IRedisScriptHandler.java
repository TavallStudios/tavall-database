package org.tavall.database.redis.script;

import java.util.List;
import org.tavall.database.redis.key.RedisKey;

/**
 * Executes a domain-owned Lua script atomically inside Redis. Scripts that combine several keys are the
 * domain owner's reconciliation and key-layout policy; this capability keeps execution behind the
 * client-free {@code tavall-database-redis-api} boundary so consumers never import a concrete client.
 *
 * <p>Arguments and returned values use plain Java types: integer replies return {@link Long}, bulk-string
 * replies return {@link String}, and array replies return {@link List} of those normalized values.</p>
 */
public interface IRedisScriptHandler {

    Object eval(String script, List<RedisKey> keys, List<String> arguments);
}
