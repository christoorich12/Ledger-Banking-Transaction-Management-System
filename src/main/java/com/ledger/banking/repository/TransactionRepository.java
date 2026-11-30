package com.ledger.banking.repository;

import com.ledger.banking.model.Domain.*;

import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;

@Repository
public class TransactionRepository {
    private final JdbcTemplate jdbc;

    public TransactionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Transaction> mapper =
            (r, n) ->
                    new Transaction(
                            r.getLong("id"),
                            r.getString("reference"),
                            r.getString("idempotency_key"),
                            TransactionType.valueOf(r.getString("transaction_type")),
                            r.getBigDecimal("amount"),
                            r.getString("description"),
                            r.getObject("from_account_id", Long.class),
                            r.getObject("to_account_id", Long.class),
                            r.getLong("created_by"),
                            r.getObject("created_at", OffsetDateTime.class),
                            r.getObject("reversal_of", Long.class));

    // Serializes retries even when their account sets differ. Hash collisions only reduce
    // concurrency.
    public void lockKey(String key) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", key);
    }

    public Optional<Transaction> byKey(String key) {
        return jdbc
                .query("SELECT * FROM transactions WHERE idempotency_key=?", mapper, key)
                .stream()
                .findFirst();
    }

    public Transaction find(long id) {
        return jdbc.query("SELECT * FROM transactions WHERE id=?", mapper, id).stream()
                .findFirst()
                .orElseThrow(
                        () -> com.ledger.banking.exception.BankingException.missing("Transaction"));
    }

    public void lockReversal(long originalId) {
        jdbc.queryForList(
                "SELECT pg_advisory_xact_lock(hashtextextended('reversal:' || CAST(? AS text),1))",
                originalId);
    }

    public boolean isReversed(long originalId) {
        return jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM transactions WHERE reversal_of=?)",
                Boolean.class,
                originalId);
    }

    public List<Transaction> recent() {
        return jdbc.query(
                "SELECT * FROM transactions ORDER BY created_at DESC,id DESC LIMIT 200", mapper);
    }

    public Transaction create(
            TransactionType type,
            Long from,
            Long to,
            BigDecimal amount,
            String description,
            String key,
            long actor,
            Long reversalOf) {
        return jdbc.queryForObject(
                "INSERT INTO"
                    + " transactions(reference,idempotency_key,transaction_type,amount,description,from_account_id,to_account_id,created_by,reversal_of)"
                    + " VALUES (?,?,?,?,?,?,?,?,?) RETURNING *",
                mapper,
                "TX-" + UUID.randomUUID(),
                key,
                type.name(),
                amount,
                description,
                from,
                to,
                actor,
                reversalOf);
    }

    public long cashGl() {
        return jdbc.queryForObject(
                "SELECT id FROM gl_accounts WHERE account_code='1000'", Long.class);
    }

    public void entry(long tx, long gl, String side, BigDecimal amount) {
        jdbc.update(
                "INSERT INTO ledger_entries(transaction_id,gl_account_id,side,amount) VALUES"
                        + " (?,?,?,?)",
                tx,
                gl,
                side,
                amount);
    }

    public void verify() {
        jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
        jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
    }
}
