package com.ledger.banking;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Exercises the actual packaged migration entrypoint and an app with runtime-only credentials. */
class MigrationPackagingIT {
    private final ObjectMapper json = new ObjectMapper();
    private String base;
    private final HttpClient http =
            HttpClient.newBuilder()
                    .cookieHandler(new CookieManager())
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();

    @Test
    void migrationOwnerAndRuntimeAppWorkAsSeparateProcesses() throws Exception {
        Path jar = Path.of("target/banking-system-1.0.0.jar").toAbsolutePath();
        assertTrue(Files.isRegularFile(jar));
        Path migrationLog = Files.createTempFile("ledger-migrations-", ".log");
        var migrate =
                process(
                        jar,
                        "-Dloader.main=com.ledger.banking.DatabaseMigrations",
                        "-cp",
                        jar.toString(),
                        "org.springframework.boot.loader.launch.PropertiesLauncher");
        migrate.environment().put("MIGRATION_USERNAME", TestDatabase.USER);
        migrate.environment().put("MIGRATION_PASSWORD", TestDatabase.PASSWORD);
        // Embedded postgres uses trust authentication. Its owner password can be empty;
        // supply any nonblank value to satisfy the migration command's configuration check.
        if (TestDatabase.PASSWORD.isEmpty())
            migrate.environment().put("MIGRATION_PASSWORD", "embedded-owner-test-password");
        Process migration = migrate.redirectOutput(migrationLog.toFile()).start();
        try {
            assertTrue(migration.waitFor(45, TimeUnit.SECONDS), "Migration process timed out");
            assertEquals(0, migration.exitValue(), Files.readString(migrationLog));
        } finally {
            migration.destroyForcibly();
        }

        String runtimeUrl = TestDatabase.URL.replaceAll("[?].*$", "");
        try (var connection =
                DriverManager.getConnection(
                        runtimeUrl, "ledger_packaged_test", "packaged-runtime-password")) {
            try (var statement = connection.createStatement();
                    var rows =
                            statement.executeQuery(
                                    "SELECT"
                                        + " current_user,has_schema_privilege(current_user,'public','CREATE'),has_table_privilege(current_user,'ledger_entries','TRUNCATE')")) {
                rows.next();
                assertEquals("ledger_packaged_test", rows.getString(1));
                assertFalse(rows.getBoolean(2));
                assertFalse(rows.getBoolean(3));
            }
        }

        Path appLog = Files.createTempFile("ledger-packaged-app-", ".log");
        var app = process(jar, "-jar", jar.toString());
        app.environment().remove("MIGRATION_USERNAME");
        app.environment().remove("MIGRATION_PASSWORD");
        app.environment().put("PORT", "0");
        app.environment().put("SERVER_ADDRESS", "127.0.0.1");
        app.environment().put("LEDGER_ADMIN_USERNAME", "manager");
        app.environment().put("LEDGER_ADMIN_PASSWORD", "packaged-manager-password");
        Process server = app.redirectOutput(appLog.toFile()).start();
        try {
            Pattern port = Pattern.compile("Tomcat started on port (\\d+)");
            long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
            while (System.nanoTime() < deadline && server.isAlive()) {
                var match = port.matcher(Files.readString(appLog));
                if (match.find()) {
                    base = "http://127.0.0.1:" + match.group(1);
                    break;
                }
                Thread.sleep(100);
            }
            assertNotNull(base, Files.readString(appLog));
            // ApplicationRunner bootstraps the manager just after the HTTP connector starts.
            boolean managerReady = false;
            while (System.nanoTime() < deadline && server.isAlive()) {
                try (var connection =
                                DriverManager.getConnection(
                                        runtimeUrl,
                                        "ledger_packaged_test",
                                        "packaged-runtime-password");
                        var statement = connection.createStatement();
                        var rows = statement.executeQuery("SELECT count(*) FROM users")) {
                    rows.next();
                    managerReady = rows.getLong(1) > 0;
                }
                if (managerReady) break;
                Thread.sleep(100);
            }
            assertTrue(managerReady, Files.readString(appLog));
            var login = get("/login");
            var token =
                    Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(login.body());
            assertTrue(token.find());
            String body =
                    "username=manager&password=packaged-manager-password&_csrf="
                            + URLEncoder.encode(token.group(1), StandardCharsets.UTF_8);
            var signedIn =
                    http.send(
                            HttpRequest.newBuilder(URI.create(base + "/login"))
                                    .header("Content-Type", "application/x-www-form-urlencoded")
                                    .POST(HttpRequest.BodyPublishers.ofString(body))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertEquals(200, signedIn.statusCode());
            var csrf = json.readTree(get("/api/csrf").body());
            var customer =
                    write(
                            "/api/customers",
                            "{\"firstName\":\"Packaged\",\"lastName\":\"Runtime\",\"email\":\"packaged@example.com\"}",
                            csrf);
            var account =
                    write(
                            "/api/accounts",
                            "{\"customerId\":"
                                    + customer.get("id")
                                    + ",\"accountType\":\"CHEQUING\"}",
                            csrf);
            var deposit =
                    write(
                            "/api/transactions/deposit",
                            "{\"accountId\":" + account.get("id") + ",\"amount\":\"100.01\"}",
                            csrf);
            assertEquals("100.01", deposit.get("amount").asText());
            write(
                    "/api/transactions/" + deposit.get("id") + "/reverse",
                    "{\"reason\":\"Packaged correction\"}",
                    csrf);
            String day = LocalDate.now(ZoneId.of("America/Toronto")).toString();
            var report =
                    json.readTree(get("/api/reports/summary?from=" + day + "&to=" + day).body());
            assertTrue(report.path("reconciliation").path("balanced").asBoolean());
            assertEquals("0.00", report.path("summary").path("deposits").asText());
        } finally {
            server.destroy();
            if (!server.waitFor(10, TimeUnit.SECONDS)) {
                server.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
            // Windows may briefly retain redirected log handles after process exit.
            appLog.toFile().deleteOnExit();
            migrationLog.toFile().deleteOnExit();
        }
    }

    private ProcessBuilder process(Path jar, String... args) {
        var command = new java.util.ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(java.util.List.of(args));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().put("DB_URL", TestDatabase.URL.replaceAll("[?].*$", ""));
        builder.environment().put("DB_USERNAME", "ledger_packaged_test");
        builder.environment().put("DB_PASSWORD", "packaged-runtime-password");
        builder.environment().put("DEBUG", "false");
        builder.environment().put("FLYWAY_ENABLED", "false");
        builder.environment().put("LEDGER_DEMO", "false");
        return builder;
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create(base + path))
                        .timeout(Duration.ofSeconds(10))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode write(String path, String body, JsonNode csrf) throws Exception {
        var response =
                http.send(
                        HttpRequest.newBuilder(URI.create(base + path))
                                .timeout(Duration.ofSeconds(10))
                                .header("Content-Type", "application/json")
                                .header(csrf.get("headerName").asText(), csrf.get("token").asText())
                                .header("Idempotency-Key", java.util.UUID.randomUUID().toString())
                                .POST(HttpRequest.BodyPublishers.ofString(body))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertTrue(response.statusCode() == 200 || response.statusCode() == 201, response.body());
        return json.readTree(response.body());
    }
}
