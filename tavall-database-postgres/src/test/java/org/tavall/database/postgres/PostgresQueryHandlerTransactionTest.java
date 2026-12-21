package org.tavall.database.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.tavall.database.postgres.exception.PostgresQueryException;

final class PostgresQueryHandlerTransactionTest {

    @Test
    void commitsAllStatementsAndRollsBackOnFailure() {
        IPostgresDatabase database = PostgresDatabaseBuilder.create()
                .jdbcUrl("jdbc:h2:mem:tavall_transaction;DB_CLOSE_DELAY=-1")
                .username("sa")
                .password("")
                .build()
                .orElseThrow();
        try {
            database.queries().executeStatement("CREATE TABLE tx_probe (id INTEGER PRIMARY KEY, label VARCHAR(32))");
            database.queries().executeInTransaction(queries -> {
                queries.executePreparedStatement("INSERT INTO tx_probe (id, label) VALUES (?, ?)", 1, "committed");
                return null;
            });
            assertEquals(Optional.of("committed"), database.queries().queryOne(
                    "SELECT label FROM tx_probe WHERE id = ?", rs -> rs.getString("label"), 1));

            assertThrows(PostgresQueryException.class, () -> database.queries().executeInTransaction(queries -> {
                queries.executePreparedStatement("INSERT INTO tx_probe (id, label) VALUES (?, ?)", 2, "rolled-back");
                throw new PostgresQueryException("abort after first write");
            }));
            assertEquals(Optional.empty(), database.queries().queryOne(
                    "SELECT label FROM tx_probe WHERE id = ?", rs -> rs.getString("label"), 2));
        } finally {
            database.close();
        }
    }
}
