package com.ledger.banking;

import org.flywaydb.core.Flyway;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

/** One-shot migration process. The web application never receives owner credentials. */
public final class DatabaseMigrations {
    private DatabaseMigrations() {}

    public static void main(String[] args) throws SQLException {
        String url = env("DB_URL", "jdbc:postgresql://localhost:5432/ledger_db");
        String owner = env("MIGRATION_USERNAME", "ledger_owner");
        String ownerPassword = required("MIGRATION_PASSWORD");
        String runtime = env("DB_USERNAME", "ledger_app");
        String runtimePassword = required("DB_PASSWORD");
        if (owner.equals(runtime))
            throw new IllegalArgumentException("Migration and runtime roles must differ");

        Flyway.configure().dataSource(url, owner, ownerPassword).load().migrate();
        try (Connection connection = DriverManager.getConnection(url, owner, ownerPassword)) {
            configureRuntime(connection, runtime, runtimePassword);
        }
        System.out.println("Migrations and runtime permissions are ready.");
    }

    public static void configureRuntime(Connection connection, String role, String password)
            throws SQLException {
        if (!role.matches("[a-z_][a-z0-9_]{2,62}"))
            throw new IllegalArgumentException("Invalid runtime role name");
        if (password.length() < 12)
            throw new IllegalArgumentException("Use at least 12 characters for DB_PASSWORD");
        connection.setAutoCommit(false);
        try {
            boolean exists;
            try (var query =
                    connection.prepareStatement(
                            "SELECT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=?)")) {
                query.setString(1, role);
                try (var rows = query.executeQuery()) {
                    rows.next();
                    exists = rows.getBoolean(1);
                }
            }
            // format(%I, %L) quotes identifiers and secrets on the server; never log this
            // statement.
            if (!exists) executeFormatted(connection, "CREATE ROLE %I LOGIN", role);
            try (var query =
                    connection.prepareStatement(
                            """
SELECT EXISTS(SELECT 1 FROM pg_class c JOIN pg_roles r ON r.oid=c.relowner WHERE r.rolname=?)
   OR EXISTS(SELECT 1 FROM pg_database d JOIN pg_roles r ON r.oid=d.datdba WHERE r.rolname=?)
   OR EXISTS(SELECT 1 FROM pg_auth_members m JOIN pg_roles r ON r.oid=m.member WHERE r.rolname=?)
""")) {
                query.setString(1, role);
                query.setString(2, role);
                query.setString(3, role);
                try (var rows = query.executeQuery()) {
                    rows.next();
                    if (rows.getBoolean(1))
                        throw new SQLException(
                                "Runtime role must not own objects or belong to other roles;"
                                        + " transfer old ownership before upgrading");
                }
            }
            executeFormatted(
                    connection,
                    "ALTER ROLE %I NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS"
                            + " NOINHERIT LOGIN",
                    role);
            try (var query =
                    connection.prepareStatement(
                            "SELECT format('ALTER ROLE %I PASSWORD %L', ?, ?)")) {
                query.setString(1, role);
                query.setString(2, password);
                try (var rows = query.executeQuery()) {
                    rows.next();
                    try (var command = connection.createStatement()) {
                        command.execute(rows.getString(1));
                    }
                }
            }
            try (var command = connection.createStatement()) {
                command.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
                command.execute("REVOKE ALL ON ALL FUNCTIONS IN SCHEMA public FROM PUBLIC");
            }
            for (String sql :
                    List.of(
                            "REVOKE ALL ON SCHEMA public FROM %I",
                            "REVOKE ALL ON ALL TABLES IN SCHEMA public FROM %I",
                            "REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM %I",
                            "REVOKE ALL ON ALL FUNCTIONS IN SCHEMA public FROM %I",
                            "GRANT USAGE ON SCHEMA public TO %I",
                            "GRANT SELECT ON"
                                + " customers,accounts,gl_accounts,users,transactions,ledger_entries,audit_logs,account_balances,account_statements,daily_volume,trial_balance"
                                + " TO %I",
                            "GRANT INSERT ON"
                                + " customers,accounts,gl_accounts,users,transactions,ledger_entries,audit_logs"
                                + " TO %I",
                            "GRANT UPDATE (first_name,last_name,email,phone) ON customers TO %I",
                            "GRANT UPDATE (status) ON accounts TO %I",
                            "GRANT UPDATE (enabled) ON users TO %I",
                            "GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO %I")) {
                executeFormatted(connection, sql, role);
            }
            connection.commit();
        } catch (SQLException | RuntimeException error) {
            connection.rollback();
            throw error;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    private static void executeFormatted(Connection connection, String sql, String role)
            throws SQLException {
        try (var query = connection.prepareStatement("SELECT format(?, CAST(? AS text))")) {
            query.setString(1, sql);
            query.setString(2, role);
            try (var rows = query.executeQuery()) {
                rows.next();
                try (var command = connection.createStatement()) {
                    command.execute(rows.getString(1));
                }
            }
        }
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Set " + key);
        return value;
    }

    private static String env(String key, String fallback) {
        return System.getenv().getOrDefault(key, fallback);
    }
}
