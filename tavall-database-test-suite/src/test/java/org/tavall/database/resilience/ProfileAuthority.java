package org.tavall.database.resilience;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.tavall.database.resilience.authority.AuthoritativeState;
import org.tavall.database.resilience.authority.AuthorityState;
import org.tavall.database.resilience.authority.AuthorityUnavailableException;
import org.tavall.database.resilience.authority.AuthorityWriteOutcome;
import org.tavall.database.resilience.authority.DataProviderRole;
import org.tavall.database.resilience.authority.IAuthorityProbe;
import org.tavall.database.resilience.authority.IAuthorityWriter;
import org.tavall.database.resilience.journal.MutationRecord;
import org.tavall.database.resilience.operation.MutationKind;

/**
 * Test-owned domain authority over a real PostgreSQL schema: an idempotent, revision-checked writer and a
 * bounded probe. Raw JDBC is confined to this test fixture; production domains use the Tavall Database entity
 * contract behind the same {@link IAuthorityWriter} interface.
 */
final class ProfileAuthority implements IAuthorityWriter, IAuthorityProbe {

    private final String jdbcUrl;
    private final String schema;
    private volatile int expectedSchemaVersion = 1;

    ProfileAuthority(String jdbcUrl, String schema) {
        this.jdbcUrl = jdbcUrl;
        this.schema = schema;
    }

    void createSchema() throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("create schema if not exists " + schema);
            statement.execute("create table if not exists " + schema + ".profile (id text primary key, revision bigint not null,"
                    + " schema_version int not null, body text not null, deleted boolean not null)");
            statement.execute("create table if not exists " + schema + ".applied_mutation (mutation_id text primary key,"
                    + " record_id text not null, revision bigint not null)");
            statement.execute("create table if not exists " + schema + ".event (mutation_id text primary key,"
                    + " record_id text not null, body text not null)");
        }
    }

    /** Simulates a deployment that changed the payload schema while the node was offline. */
    void migrateSchemaVersion(int version) {
        expectedSchemaVersion = version;
    }

    @Override
    public String providerName() {
        return "postgres-" + schema;
    }

    @Override
    public DataProviderRole role() {
        return DataProviderRole.DURABLE_AUTHORITY;
    }

    @Override
    public AuthorityState probe() {
        try (Connection connection = connect()) {
            return connection.isValid(2) ? AuthorityState.AVAILABLE : AuthorityState.UNREACHABLE;
        } catch (SQLException exception) {
            return AuthorityState.UNREACHABLE;
        }
    }

    @Override
    public AuthorityWriteOutcome write(MutationRecord record) throws AuthorityUnavailableException {
        if (record.kind() != MutationKind.APPEND && record.schemaVersion() != expectedSchemaVersion) {
            throw new IllegalStateException("authority expects schema " + expectedSchemaVersion + " but got "
                    + record.schemaVersion() + " for " + record.mutationId());
        }
        try (Connection connection = connectOrUnavailable()) {
            connection.setAutoCommit(false);
            try {
                AuthorityWriteOutcome outcome = writeInTransaction(connection, record);
                connection.commit();
                return outcome;
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            if (unavailable(exception)) {
                throw new AuthorityUnavailableException("postgres unreachable: " + exception.getMessage(), exception);
            }
            if ("23505".equals(exception.getSQLState())) {
                return write(record);
            }
            throw new IllegalStateException("authority write failed", exception);
        }
    }

    Optional<StoredProfile> profile(String id) throws SQLException {
        try (Connection connection = connect(); PreparedStatement select = connection.prepareStatement(
                "select revision, schema_version, body, deleted from " + schema + ".profile where id = ?")) {
            select.setString(1, id);
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? Optional.of(new StoredProfile(row.getLong(1), row.getInt(2), row.getString(3),
                        row.getBoolean(4))) : Optional.empty();
            }
        }
    }

    long count(String table) throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("select count(*) from " + schema + "." + table)) {
            row.next();
            return row.getLong(1);
        }
    }

    private AuthorityWriteOutcome writeInTransaction(Connection connection, MutationRecord record) throws SQLException {
        try (PreparedStatement applied = connection.prepareStatement(
                "select revision from " + schema + ".applied_mutation where mutation_id = ?")) {
            applied.setString(1, record.mutationId());
            try (ResultSet row = applied.executeQuery()) {
                if (row.next()) {
                    return AuthorityWriteOutcome.alreadyCommitted(row.getLong(1));
                }
            }
        }
        String body = new String(record.payload(), StandardCharsets.UTF_8);
        if (record.kind() == MutationKind.APPEND) {
            try (PreparedStatement insert = connection.prepareStatement(
                    "insert into " + schema + ".event (mutation_id, record_id, body) values (?, ?, ?)")) {
                insert.setString(1, record.mutationId());
                insert.setString(2, record.recordId());
                insert.setString(3, body);
                insert.executeUpdate();
            }
            markApplied(connection, record, 0);
            return AuthorityWriteOutcome.committed(0);
        }
        Optional<StoredProfile> current;
        try (PreparedStatement select = connection.prepareStatement("select revision, schema_version, body, deleted from "
                + schema + ".profile where id = ? for update")) {
            select.setString(1, record.recordId());
            try (ResultSet row = select.executeQuery()) {
                current = row.next() ? Optional.of(new StoredProfile(row.getLong(1), row.getInt(2), row.getString(3),
                        row.getBoolean(4))) : Optional.empty();
            }
        }
        long currentRevision = current.map(StoredProfile::revision).orElse(0L);
        if (currentRevision != record.baseRevision()) {
            StoredProfile state = current.orElse(new StoredProfile(0, record.schemaVersion(), "", false));
            return AuthorityWriteOutcome.conflict(new AuthoritativeState(state.revision(), 0, state.schemaVersion(),
                    state.deleted(), state.body().getBytes(StandardCharsets.UTF_8)),
                    "base " + record.baseRevision() + " != authoritative " + currentRevision);
        }
        long revision = currentRevision + 1;
        try (PreparedStatement upsert = connection.prepareStatement("insert into " + schema
                + ".profile (id, revision, schema_version, body, deleted) values (?, ?, ?, ?, ?) on conflict (id) do update"
                + " set revision = excluded.revision, schema_version = excluded.schema_version, body = excluded.body,"
                + " deleted = excluded.deleted")) {
            upsert.setString(1, record.recordId());
            upsert.setLong(2, revision);
            upsert.setInt(3, record.schemaVersion());
            upsert.setString(4, body);
            upsert.setBoolean(5, record.kind() == MutationKind.DELETE);
            upsert.executeUpdate();
        }
        markApplied(connection, record, revision);
        return AuthorityWriteOutcome.committed(revision);
    }

    private void markApplied(Connection connection, MutationRecord record, long revision) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("insert into " + schema
                + ".applied_mutation (mutation_id, record_id, revision) values (?, ?, ?)")) {
            insert.setString(1, record.mutationId());
            insert.setString(2, record.recordId());
            insert.setLong(3, revision);
            insert.executeUpdate();
        }
    }

    private Connection connectOrUnavailable() throws AuthorityUnavailableException {
        try {
            return connect();
        } catch (SQLException exception) {
            throw new AuthorityUnavailableException("postgres unreachable: " + exception.getMessage(), exception);
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, "postgres", "outage-test");
    }

    private static boolean unavailable(SQLException exception) {
        String state = exception.getSQLState();
        return state == null || state.startsWith("08") || state.startsWith("57P");
    }

    /** Parses {@code field=value|epoch|mutationId} lines. */
    static Map<String, String[]> parse(String body) {
        Map<String, String[]> fields = new LinkedHashMap<>();
        for (String line : body.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            int separator = line.indexOf('=');
            fields.put(line.substring(0, separator), line.substring(separator + 1).split("\\|"));
        }
        return fields;
    }

    record StoredProfile(long revision, int schemaVersion, String body, boolean deleted) {
        Map<String, String> values() {
            Map<String, String> values = new java.util.TreeMap<>();
            parse(body).forEach((field, parts) -> values.put(field, parts[0]));
            return values;
        }
    }
}
