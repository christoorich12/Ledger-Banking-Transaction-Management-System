package com.ledger.banking;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

import org.testcontainers.containers.PostgreSQLContainer;

/** Real PostgreSQL: embedded by default; opt into Docker with LEDGER_TESTCONTAINERS=true. */
final class TestDatabase {
    static final String URL;
    static final String USER;
    static final String PASSWORD;
    static final AutoCloseable DATABASE;

    static {
        try {
            if (Boolean.parseBoolean(System.getenv("LEDGER_TESTCONTAINERS"))) {
                var pg = new PostgreSQLContainer<>("postgres:17-alpine");
                pg.start();
                URL = pg.getJdbcUrl();
                USER = pg.getUsername();
                PASSWORD = pg.getPassword();
                DATABASE = pg;
            } else {
                var pg = EmbeddedPostgres.builder().setPort(0).start();
                URL = pg.getJdbcUrl("postgres", "postgres");
                USER = "postgres";
                PASSWORD = "";
                DATABASE = pg;
            }
            Runtime.getRuntime()
                    .addShutdownHook(
                            new Thread(
                                    () -> {
                                        try {
                                            DATABASE.close();
                                        } catch (Exception ignored) {
                                        }
                                    }));
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private TestDatabase() {}
}
