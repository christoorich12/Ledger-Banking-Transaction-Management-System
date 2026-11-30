package com.ledger.banking.service;

import com.ledger.banking.dto.Requests.EmployeeInput;
import com.ledger.banking.exception.BankingException;
import com.ledger.banking.repository.BankingRepository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class EmployeeService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final BankingRepository bank;

    public EmployeeService(JdbcTemplate jdbc, PasswordEncoder encoder, BankingRepository bank) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.bank = bank;
    }

    public List<Map<String, Object>> list() {
        return jdbc.queryForList(
                "SELECT id,username,role,enabled,created_at FROM users ORDER BY id");
    }

    @Transactional
    public Map<String, Object> create(EmployeeInput input, String username) {
        if (input.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
            throw BankingException.invalid("Password exceeds 72 UTF-8 bytes");
        long id =
                jdbc.queryForObject(
                        "INSERT INTO users(username,password_hash,role) VALUES (?,?,?) RETURNING"
                                + " id",
                        Long.class,
                        input.username(),
                        encoder.encode(input.password()),
                        input.role().name());
        bank.audit(bank.actor(username), "EMPLOYEE_CREATED", "USER", id, "Role: " + input.role());
        return jdbc.queryForMap("SELECT id,username,role,enabled FROM users WHERE id=?", id);
    }

    @Transactional
    public void enable(long id, boolean enabled, String username) {
        // A manager cannot disable their own session or remove the last enabled manager.
        jdbc.queryForList("SELECT id FROM users WHERE role='MANAGER' ORDER BY id FOR UPDATE");
        long actor = bank.actor(username);
        if (id == actor && !enabled)
            throw BankingException.conflict("You cannot disable your own employee account");
        var employee = jdbc.queryForList("SELECT role FROM users WHERE id=? FOR UPDATE", id);
        if (employee.isEmpty()) throw BankingException.missing("Employee");
        if (!enabled
                && employee.getFirst().get("role").equals("MANAGER")
                && jdbc.queryForObject(
                                "SELECT count(*) FROM users WHERE role='MANAGER' AND enabled",
                                Long.class)
                        <= 1)
            throw BankingException.conflict("At least one enabled manager is required");
        jdbc.update("UPDATE users SET enabled=? WHERE id=?", enabled, id);
        bank.audit(actor, "EMPLOYEE_STATUS", "USER", id, enabled ? "Enabled" : "Disabled");
    }
}
