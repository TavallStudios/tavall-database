package org.tavall.database.redis;

import org.tavall.database.core.database.IDatabase;
import org.tavall.database.core.database.IDatabaseType;
import org.tavall.database.redis.connection.IRedisConnectionHandler;
import org.tavall.database.redis.lease.IRedisLeaseHandler;
import org.tavall.database.redis.query.IRedisQueryHandler;
import org.tavall.database.redis.hash.IRedisHashHandler;
import org.tavall.database.redis.record.IRedisVersionedRecordHandler;
import org.tavall.database.redis.script.IRedisScriptHandler;
import org.tavall.database.redis.set.IRedisSetHandler;
import org.tavall.database.redis.stream.IRedisStreamHandler;

/**
 * Provider-neutral Redis database. Exposes typed string operations, expiring leases, and fenced versioned
 * records; no concrete client type is reachable from this contract.
 */
public interface IRedisDatabase extends IDatabase {

    @Override
    IDatabaseType<IRedisDatabase, IRedisDatabaseBuilder> getDatabaseType();

    @Override
    IRedisConfigData getConfigData();

    IRedisConnectionHandler connections();

    @Override
    IRedisQueryHandler queries();

    IRedisLeaseHandler leases();

    IRedisVersionedRecordHandler records();

    /** Typed hash operations; providers that do not support hashes reject the call. */
    default IRedisHashHandler hashes() {
        throw new UnsupportedOperationException("Redis provider does not support hash operations");
    }

    /** Typed set operations; providers that do not support sets reject the call. */
    default IRedisSetHandler sets() {
        throw new UnsupportedOperationException("Redis provider does not support set operations");
    }

    /** Typed stream operations; providers that do not support streams reject the call. */
    default IRedisStreamHandler streams() {
        throw new UnsupportedOperationException("Redis provider does not support stream operations");
    }

    /** Domain-owned atomic Lua scripts; providers that do not support scripts reject the call. */
    default IRedisScriptHandler scripts() {
        throw new UnsupportedOperationException("Redis provider does not support script operations");
    }
}

