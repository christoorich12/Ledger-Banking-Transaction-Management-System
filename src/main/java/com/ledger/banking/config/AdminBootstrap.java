package com.ledger.banking.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@org.springframework.core.annotation.Order(1)
public class AdminBootstrap implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final String username, password;

    public AdminBootstrap(
            JdbcTemplate jdbc,
            PasswordEncoder encoder,
            @Value("${ledger.admin.username}") String username,
            @Value("${ledger.admin.password}") String password) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.username = username;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(746538291)");
        if (jdbc.queryForObject("SELECT count(*) FROM users", Long.class) > 0) return;
        if (password.length() < 12
                || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
            throw new IllegalStateException(
                    "Set LEDGER_ADMIN_PASSWORD to 12 or more characters (at most 72 UTF-8 bytes)"
                            + " for first startup");
        if (!username.matches("[A-Za-z0-9._-]{3,80}"))
            throw new IllegalStateException("Invalid bootstrap username");
        long id =
                jdbc.queryForObject(
                        "INSERT INTO users(username,password_hash,role) VALUES (?,?,'MANAGER')"
                                + " RETURNING id",
                        Long.class,
                        username,
                        encoder.encode(password));
        jdbc.update(
                "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,details) VALUES"
                        + " (?,'EMPLOYEE_BOOTSTRAPPED','USER',?,'Initial manager')",
                id,
                id);
    }
}
