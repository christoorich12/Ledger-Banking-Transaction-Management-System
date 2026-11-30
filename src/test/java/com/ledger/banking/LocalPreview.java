package com.ledger.banking;

import org.springframework.boot.SpringApplication;

import java.util.Map;

/** Disposable local preview; never used by the packaged application. */
public class LocalPreview {
    public static void main(String[] args) {
        var app = new SpringApplication(LedgerApplication.class);
        String password = System.getenv("LEDGER_ADMIN_PASSWORD");
        if (password == null || password.isBlank())
            throw new IllegalArgumentException(
                    "Set LEDGER_ADMIN_PASSWORD before starting the preview");
        Map<String, Object> preview =
                Map.of(
                        "spring.datasource.url",
                        TestDatabase.URL,
                        "spring.datasource.username",
                        TestDatabase.USER,
                        "spring.datasource.password",
                        TestDatabase.PASSWORD,
                        "spring.flyway.enabled",
                        "true",
                        "ledger.admin.password",
                        password,
                        "ledger.demo",
                        "true",
                        "debug",
                        "false");
        app.addInitializers(
                context ->
                        context.getEnvironment()
                                .getPropertySources()
                                .addFirst(
                                        new org.springframework.core.env.MapPropertySource(
                                                "disposable-preview", preview)));
        app.run(args);
    }
}
