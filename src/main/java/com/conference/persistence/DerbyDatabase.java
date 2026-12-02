package com.conference.persistence;

import java.io.ByteArrayInputStream;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.function.Supplier;

/** Owns JDBC connections and the unit of work shared by the DAO methods. */
final class DerbyDatabase {
    // An embedded database belongs to one JVM. Serialize units of work before
    // reading business state, including when two repository instances share a path.
    private static final Object JDBC_LOCK = new Object();

    private final String url;
    private final Driver driver;
    private final ThreadLocal<Connection> active = new ThreadLocal<>();

    DerbyDatabase(String url) {
        this.url = url;
        this.driver = ServiceLoader.load(Driver.class, DerbyDatabase.class.getClassLoader())
                .stream()
                .filter(provider -> provider.type().getName().startsWith("org.apache.derby."))
                .findFirst().map(ServiceLoader.Provider::get)
                .orElseThrow(() -> new IllegalStateException("Derby JDBC driver is missing."));
    }

    void initialize(Runnable initializer) {
        unitOfWork(true, () -> { initializer.run(); return null; });
    }

    void transaction(Runnable action) {
        unitOfWork(false, () -> { action.run(); return null; });
    }

    <T> T read(SqlWork<T> work) {
        return unitOfWork(false, () -> run(work));
    }

    int update(String sql, Object... values) {
        return run(connection -> {
            try (PreparedStatement statement = prepare(connection, sql, values)) {
                return statement.executeUpdate();
            }
        });
    }

    <T> List<T> query(String sql, RowMapper<T> mapper, Object... values) {
        return run(connection -> {
            try (PreparedStatement statement = prepare(connection, sql, values);
                 ResultSet rows = statement.executeQuery()) {
                List<T> result = new ArrayList<>();
                while (rows.next()) result.add(mapper.map(rows));
                return result;
            }
        });
    }

    private PreparedStatement prepare(Connection connection, String sql, Object[] values) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < values.length; i++) {
                if (values[i] == null) statement.setNull(i + 1, Types.VARCHAR);
                else if (values[i] instanceof String text) statement.setString(i + 1, text);
                else if (values[i] instanceof byte[] bytes)
                    statement.setBinaryStream(i + 1, new ByteArrayInputStream(bytes), bytes.length);
                else statement.setObject(i + 1, values[i]);
            }
            return statement;
        } catch (SQLException | RuntimeException e) {
            try { statement.close(); } catch (SQLException close) { e.addSuppressed(close); }
            throw e;
        }
    }

    private <T> T unitOfWork(boolean create, Supplier<T> action) {
        if (active.get() != null) return action.get();
        synchronized (JDBC_LOCK) {
            Properties options = new Properties();
            if (create) options.setProperty("create", "true");
            try (Connection connection = driver.connect(url, options)) {
                connection.setAutoCommit(false);
                active.set(connection);
                try {
                    T result = action.get();
                    connection.commit();
                    return result;
                } catch (SQLException | RuntimeException | Error e) {
                    try { connection.rollback(); } catch (SQLException rollback) { e.addSuppressed(rollback); }
                    throw e;
                } finally {
                    active.remove();
                }
            } catch (SQLException e) {
                throw storageError(e);
            }
        }
    }

    private <T> T run(SqlWork<T> work) {
        try {
            return work.run(active.get());
        } catch (SQLException e) {
            throw storageError(e);
        }
    }

    private StorageException storageError(SQLException cause) {
        String state = cause.getSQLState();
        String reason = switch (state == null ? "" : state) {
            case "22001" -> "A value is too long to store.";
            case "23505" -> "A record with the same key already exists.";
            case "23503" -> "A related record is missing or in use.";
            default -> "Derby could not complete the operation (SQL state " + state + ").";
        };
        return new StorageException(reason, cause);
    }

    void shutdown() {
        synchronized (JDBC_LOCK) {
            Properties options = new Properties();
            options.setProperty("shutdown", "true");
            try (Connection ignored = driver.connect(url, options)) {
                throw new IllegalStateException("Derby did not report a clean shutdown.");
            } catch (SQLException e) {
                // Derby reports successful per-database shutdown through this SQLState.
                if (!"08006".equals(e.getSQLState())) throw storageError(e);
            }
        }
    }

    @FunctionalInterface interface SqlWork<T> { T run(Connection connection) throws SQLException; }
    @FunctionalInterface interface RowMapper<T> { T map(ResultSet row) throws SQLException; }
}
