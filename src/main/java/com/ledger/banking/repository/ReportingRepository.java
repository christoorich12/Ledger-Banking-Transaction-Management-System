package com.ledger.banking.repository;

import com.ledger.banking.exception.BankingException;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.*;

@Repository
@org.springframework.transaction.annotation.Transactional(
        readOnly = true,
        isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class ReportingRepository {
    private final JdbcTemplate jdbc;

    public ReportingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> dashboard() {
        Map<String, Object> result =
                new LinkedHashMap<>(
                        jdbc.queryForMap(
                                """
SELECT (SELECT COALESCE(sum(balance),0) FROM account_balances) AS total_deposits,
 (SELECT count(*) FROM accounts WHERE status='ACTIVE') AS active_accounts,
 (SELECT count(*) FROM transactions) AS transactions,
 (SELECT count(*) FROM customers) AS customers,
 (SELECT count(*) FROM transactions WHERE (created_at AT TIME ZONE 'America/Toronto')::date=(CURRENT_TIMESTAMP AT TIME ZONE 'America/Toronto')::date) AS daily_transactions
"""));
        result.put(
                "monthly_deposits",
                jdbc.queryForList(
                        """
SELECT to_char(m.month,'Mon') AS month, COALESCE(sum(t.amount),0) AS amount
FROM generate_series(date_trunc('month',CURRENT_TIMESTAMP AT TIME ZONE 'America/Toronto')-interval '5 months',
date_trunc('month',CURRENT_TIMESTAMP AT TIME ZONE 'America/Toronto'),interval '1 month') AS m(month)
LEFT JOIN transactions t ON date_trunc('month',t.created_at AT TIME ZONE 'America/Toronto')=m.month AND t.transaction_type='DEPOSIT'
GROUP BY m.month ORDER BY m.month
"""));
        return result;
    }

    public Map<String, Object> reports(LocalDate from, LocalDate to) {
        checkDates(from, to);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(
                "volume",
                jdbc.queryForList(
                        "SELECT * FROM daily_volume WHERE day BETWEEN ? AND ? ORDER BY day"
                                + " DESC,transaction_type",
                        from,
                        to));
        result.put(
                "trial_balance",
                jdbc.queryForList("SELECT * FROM trial_balance ORDER BY account_code"));
        var totals =
                jdbc.queryForMap(
                        "SELECT COALESCE(sum(debits),0) AS total_debits, COALESCE(sum(credits),0)"
                                + " AS total_credits, COALESCE(sum(debits-credits),0) AS difference"
                                + " FROM trial_balance");
        long invalidTransactions =
                jdbc.queryForObject(
                        """
SELECT count(*) FROM (
    SELECT t.id FROM transactions t LEFT JOIN ledger_entries e ON e.transaction_id=t.id
    GROUP BY t.id HAVING count(e.id)<>2
       OR COALESCE(sum(CASE WHEN e.side='DEBIT' THEN e.amount ELSE -e.amount END),0)<>0
) invalid
""",
                        Long.class);
        totals.put("invalid_transactions", invalidTransactions);
        totals.put(
                "balanced",
                ((java.math.BigDecimal) totals.get("difference")).signum() == 0
                        && invalidTransactions == 0);
        result.put("reconciliation", totals);
        result.put(
                "summary",
                jdbc.queryForMap(
                        """
SELECT COALESCE(sum(CASE WHEN t.transaction_type='DEPOSIT' THEN t.amount
    WHEN t.transaction_type='REVERSAL' AND o.transaction_type='DEPOSIT' THEN -t.amount ELSE 0 END),0) AS deposits,
COALESCE(sum(CASE WHEN t.transaction_type='WITHDRAWAL' THEN t.amount
    WHEN t.transaction_type='REVERSAL' AND o.transaction_type='WITHDRAWAL' THEN -t.amount ELSE 0 END),0) AS withdrawals,
COALESCE(sum(CASE WHEN t.transaction_type='TRANSFER' THEN t.amount
    WHEN t.transaction_type='REVERSAL' AND o.transaction_type='TRANSFER' THEN -t.amount ELSE 0 END),0) AS transfers,
count(*) AS transaction_count
FROM transactions t LEFT JOIN transactions o ON o.id=t.reversal_of
WHERE (t.created_at AT TIME ZONE 'America/Toronto')::date BETWEEN ? AND ?
""",
                        from,
                        to));
        result.put(
                "top_customers",
                jdbc.queryForList(
                        "SELECT c.id,c.first_name || ' ' || c.last_name AS name,sum(b.balance) AS"
                            + " balance FROM customers c JOIN accounts a ON a.customer_id=c.id JOIN"
                            + " account_balances b ON b.account_id=a.id GROUP BY c.id ORDER BY"
                            + " balance DESC LIMIT 10"));
        return result;
    }

    public List<Map<String, Object>> statement(long id, LocalDate from, LocalDate to) {
        checkDates(from, to);
        return jdbc.queryForList(
                "SELECT * FROM account_statements WHERE account_id=? AND (created_at AT TIME ZONE"
                        + " 'America/Toronto')::date BETWEEN ? AND ? ORDER BY"
                        + " created_at,transaction_id",
                id,
                from,
                to);
    }

    public List<Map<String, Object>> audit() {
        return jdbc.queryForList(
                "SELECT a.*,u.username FROM audit_logs a JOIN users u ON u.id=a.actor_id ORDER BY"
                        + " a.id DESC LIMIT 500");
    }

    private void checkDates(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) throw BankingException.invalid("Start date must not follow end date");
    }
}
