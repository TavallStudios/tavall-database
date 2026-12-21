package org.tavall.database.postgres.query;

import java.util.function.Function;
import org.tavall.database.core.query.IDatabaseQueryHandler;

public interface IPostgresQueryHandler extends IDatabaseQueryHandler {

    /**
     * Executes one trusted SQL statement without JDBC parameter binding.
     *
     * <p>This boundary is for schema and database-owned statements that use
     * SQL syntax such as PostgreSQL dollar-quoted function bodies. Callers
     * must not interpolate untrusted values into the statement.</p>
     */
    boolean executeStatement(String sql);

    /**
     * Runs {@code work} inside one Tavall Database-owned transaction. The supplied query handler is bound to
     * that transaction and throws {@link org.tavall.database.postgres.exception.PostgresQueryException} on SQL
     * failure so the transaction rolls back; a normal return commits. Application code never owns the
     * connection, transaction callback, commit, or rollback.
     */
    default <T> T executeInTransaction(Function<IPostgresQueryHandler, T> work) {
        throw new UnsupportedOperationException("PostgreSQL provider does not support transactions");
    }
}
