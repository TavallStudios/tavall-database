package org.tavall.database.postgres.query;

import org.tavall.database.core.query.IDatabaseResultMapper;
import org.tavall.database.postgres.connection.IPostgresConnectionHandler;
import org.tavall.database.postgres.exception.PostgresQueryException;
import org.tavall.logging.Log;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

public final class PostgresQueryHandler implements IPostgresQueryHandler {

    private final IPostgresConnectionHandler connectionHandler;

    public PostgresQueryHandler(IPostgresConnectionHandler connectionHandler) {
        this.connectionHandler = connectionHandler;
    }

    @Override
    public boolean executeStatement(String sql) {
        if (sql == null || sql.isBlank()) {
            PostgresQueryException exception = new PostgresQueryException(
                    "Unable to execute PostgreSQL statement because sql is null or blank."
            );
            Log.exception(exception);
            return false;
        }

        Log.info("Executing PostgreSQL statement: " + normalizeSql(sql));

        Optional<Connection> connectionOptional = connectionHandler.openConnection();
        if (connectionOptional.isEmpty()) {
            return false;
        }

        Connection connection = connectionOptional.get();
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
            return true;
        } catch (SQLException exception) {
            PostgresQueryException postgresQueryException = new PostgresQueryException(
                    "Unable to execute PostgreSQL statement.",
                    exception
            );
            Log.exception(postgresQueryException);
            return false;
        } finally {
            connectionHandler.closeConnection(connection);
        }
    }

    @Override
    public boolean executePreparedStatement(String sql, Object... params) {
        int updateCount = executePreparedStatementAndCount(sql, params);
        return updateCount >= 0;
    }

    @Override
    public int executePreparedStatementAndCount(String sql, Object... params) {
        if (sql == null || sql.isBlank()) {
            PostgresQueryException exception = new PostgresQueryException(
                    "Unable to execute PostgreSQL prepared statement because sql is null or blank."
            );
            Log.exception(exception);
            return -1;
        }

        Log.info("Executing PostgreSQL prepared statement: " + normalizeSql(sql));

        Optional<Connection> connectionOptional = connectionHandler.openConnection();
        if (connectionOptional.isEmpty()) {
            return -1;
        }

        Connection connection = connectionOptional.get();
        try (PreparedStatement preparedStatement = connection.prepareStatement(sql)) {
            bindParameters(preparedStatement, params);
            return preparedStatement.executeUpdate();
        } catch (SQLException exception) {
            PostgresQueryException postgresQueryException = new PostgresQueryException(
                    "Unable to execute PostgreSQL prepared statement.",
                    exception
            );
            Log.exception(postgresQueryException);
            return -1;
        } finally {
            connectionHandler.closeConnection(connection);
        }
    }

    @Override
    public <T> Optional<T> queryOne(String sql, IDatabaseResultMapper<T> resultMapper, Object... params) {
        if (sql == null || sql.isBlank()) {
            PostgresQueryException exception = new PostgresQueryException(
                    "Unable to execute PostgreSQL query because sql is null or blank."
            );
            Log.exception(exception);
            return Optional.empty();
        }
        if (resultMapper == null) {
            PostgresQueryException exception = new PostgresQueryException(
                    "Unable to execute PostgreSQL query because result mapper is null."
            );
            Log.exception(exception);
            return Optional.empty();
        }

        Log.info("Executing PostgreSQL query one: " + normalizeSql(sql));

        Optional<Connection> connectionOptional = connectionHandler.openConnection();
        if (connectionOptional.isEmpty()) {
            return Optional.empty();
        }

        Connection connection = connectionOptional.get();
        try (PreparedStatement preparedStatement = connection.prepareStatement(sql)) {
            bindParameters(preparedStatement, params);
            try (ResultSet resultSet = preparedStatement.executeQuery()) {
                if (!resultSet.next()) {
                    return Optional.empty();
                }
                T mappedValue = resultMapper.map(resultSet);
                return Optional.ofNullable(mappedValue);
            }
        } catch (SQLException exception) {
            PostgresQueryException postgresQueryException = new PostgresQueryException(
                    "Unable to execute PostgreSQL query.",
                    exception
            );
            Log.exception(postgresQueryException);
            return Optional.empty();
        } finally {
            connectionHandler.closeConnection(connection);
        }
    }

    @Override
    public <T> List<T> queryList(String sql, IDatabaseResultMapper<T> resultMapper, Object... params) {
        if (sql == null || sql.isBlank()) {
            PostgresQueryException exception = new PostgresQueryException(
                    "Unable to execute PostgreSQL query because sql is null or blank."
            );
            Log.exception(exception);
            return List.of();
        }
        if (resultMapper == null) {
            PostgresQueryException exception = new PostgresQueryException(
                    "Unable to execute PostgreSQL query because result mapper is null."
            );
            Log.exception(exception);
            return List.of();
        }

        Log.info("Executing PostgreSQL query list: " + normalizeSql(sql));

        Optional<Connection> connectionOptional = connectionHandler.openConnection();
        if (connectionOptional.isEmpty()) {
            return List.of();
        }

        Connection connection = connectionOptional.get();
        try (PreparedStatement preparedStatement = connection.prepareStatement(sql)) {
            bindParameters(preparedStatement, params);
            try (ResultSet resultSet = preparedStatement.executeQuery()) {
                List<T> results = new ArrayList<>();
                while (resultSet.next()) {
                    T mappedValue = resultMapper.map(resultSet);
                    results.add(mappedValue);
                }
                return results;
            }
        } catch (SQLException exception) {
            PostgresQueryException postgresQueryException = new PostgresQueryException(
                    "Unable to execute PostgreSQL query list.",
                    exception
            );
            Log.exception(postgresQueryException);
            return List.of();
        } finally {
            connectionHandler.closeConnection(connection);
        }
    }

    @Override
    public <T> T executeInTransaction(Function<IPostgresQueryHandler, T> work) {
        Objects.requireNonNull(work, "work");
        Optional<Connection> connectionOptional = connectionHandler.openConnection();
        if (connectionOptional.isEmpty()) {
            throw new PostgresQueryException("Unable to open PostgreSQL connection for transaction.");
        }
        Connection connection = connectionOptional.get();
        try {
            boolean initialAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                T result = work.apply(new TransactionalQueryHandler(connection));
                connection.commit();
                return result;
            } catch (RuntimeException | Error failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            } finally {
                try {
                    connection.setAutoCommit(initialAutoCommit);
                } catch (SQLException ignored) {
                    // Closing the connection discards any remaining transaction state.
                }
            }
        } catch (SQLException exception) {
            throw new PostgresQueryException("Unable to execute PostgreSQL transaction.", exception);
        } finally {
            connectionHandler.closeConnection(connection);
        }
    }

    private final class TransactionalQueryHandler implements IPostgresQueryHandler {

        private final Connection connection;

        private TransactionalQueryHandler(Connection connection) {
            this.connection = connection;
        }

        @Override
        public boolean executeStatement(String sql) {
            if (sql == null || sql.isBlank()) {
                throw new PostgresQueryException("Unable to execute PostgreSQL statement because sql is null or blank.");
            }
            Log.info("Executing PostgreSQL statement: " + normalizeSql(sql));
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
                return true;
            } catch (SQLException exception) {
                throw new PostgresQueryException("Unable to execute PostgreSQL statement.", exception);
            }
        }

        @Override
        public boolean executePreparedStatement(String sql, Object... params) {
            return executePreparedStatementAndCount(sql, params) >= 0;
        }

        @Override
        public int executePreparedStatementAndCount(String sql, Object... params) {
            if (sql == null || sql.isBlank()) {
                throw new PostgresQueryException(
                        "Unable to execute PostgreSQL prepared statement because sql is null or blank.");
            }
            Log.info("Executing PostgreSQL prepared statement: " + normalizeSql(sql));
            try (PreparedStatement preparedStatement = connection.prepareStatement(sql)) {
                bindParameters(preparedStatement, params);
                return preparedStatement.executeUpdate();
            } catch (SQLException exception) {
                throw new PostgresQueryException("Unable to execute PostgreSQL prepared statement.", exception);
            }
        }

        @Override
        public <T> Optional<T> queryOne(String sql, IDatabaseResultMapper<T> resultMapper, Object... params) {
            if (sql == null || sql.isBlank()) {
                throw new PostgresQueryException("Unable to execute PostgreSQL query because sql is null or blank.");
            }
            if (resultMapper == null) {
                throw new PostgresQueryException("Unable to execute PostgreSQL query because result mapper is null.");
            }
            Log.info("Executing PostgreSQL query one: " + normalizeSql(sql));
            try (PreparedStatement preparedStatement = connection.prepareStatement(sql)) {
                bindParameters(preparedStatement, params);
                try (ResultSet resultSet = preparedStatement.executeQuery()) {
                    if (!resultSet.next()) {
                        return Optional.empty();
                    }
                    return Optional.ofNullable(resultMapper.map(resultSet));
                }
            } catch (SQLException exception) {
                throw new PostgresQueryException("Unable to execute PostgreSQL query.", exception);
            }
        }

        @Override
        public <T> List<T> queryList(String sql, IDatabaseResultMapper<T> resultMapper, Object... params) {
            if (sql == null || sql.isBlank()) {
                throw new PostgresQueryException("Unable to execute PostgreSQL query because sql is null or blank.");
            }
            if (resultMapper == null) {
                throw new PostgresQueryException("Unable to execute PostgreSQL query because result mapper is null.");
            }
            Log.info("Executing PostgreSQL query list: " + normalizeSql(sql));
            try (PreparedStatement preparedStatement = connection.prepareStatement(sql)) {
                bindParameters(preparedStatement, params);
                try (ResultSet resultSet = preparedStatement.executeQuery()) {
                    List<T> results = new ArrayList<>();
                    while (resultSet.next()) {
                        results.add(resultMapper.map(resultSet));
                    }
                    return results;
                }
            } catch (SQLException exception) {
                throw new PostgresQueryException("Unable to execute PostgreSQL query list.", exception);
            }
        }
    }

    private void bindParameters(PreparedStatement preparedStatement, Object... params) throws SQLException {
        if (params == null) {
            return;
        }

        for (int index = 0; index < params.length; index++) {
            Object value = params[index];
            if (value instanceof String text) {
                preparedStatement.setString(index + 1, text);
            } else {
                preparedStatement.setObject(index + 1, value);
            }
        }
    }

    private String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}
