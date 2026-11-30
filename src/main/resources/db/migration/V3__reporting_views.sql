CREATE VIEW account_balances AS
SELECT a.id AS account_id, COALESCE(sum(CASE WHEN e.side='CREDIT' THEN e.amount ELSE -e.amount END),0)::NUMERIC(19,2) AS balance
FROM accounts a LEFT JOIN ledger_entries e ON e.gl_account_id=a.gl_account_id GROUP BY a.id;
CREATE VIEW account_statements AS
SELECT a.id AS account_id,t.id AS transaction_id,t.reference,t.transaction_type,t.description,t.created_at,
 CASE WHEN e.side='CREDIT' THEN e.amount ELSE -e.amount END AS amount,
 sum(CASE WHEN e.side='CREDIT' THEN e.amount ELSE -e.amount END)
 OVER (PARTITION BY a.id ORDER BY t.created_at,t.id ROWS UNBOUNDED PRECEDING) AS running_balance
FROM accounts a JOIN ledger_entries e ON e.gl_account_id=a.gl_account_id JOIN transactions t ON t.id=e.transaction_id;
CREATE VIEW daily_volume AS
SELECT (created_at AT TIME ZONE 'America/Toronto')::date AS day,transaction_type,count(*) AS transaction_count,sum(amount) AS total_amount
FROM transactions GROUP BY 1,2;
CREATE VIEW trial_balance AS
SELECT g.id,g.account_code,g.name,g.account_class,
 COALESCE(sum(e.amount) FILTER (WHERE e.side='DEBIT'),0) AS debits,
 COALESCE(sum(e.amount) FILTER (WHERE e.side='CREDIT'),0) AS credits
FROM gl_accounts g LEFT JOIN ledger_entries e ON e.gl_account_id=g.id GROUP BY g.id;
