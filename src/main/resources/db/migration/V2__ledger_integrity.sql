-- Validate the whole event at commit, after both postings exist.
CREATE FUNCTION verify_postings() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE tx_id BIGINT; n INT; net NUMERIC; debit_gl BIGINT; credit_gl BIGINT; event transactions%ROWTYPE;
BEGIN
 IF TG_TABLE_NAME = 'transactions' THEN
  tx_id := NEW.id;
 ELSE
  tx_id := NEW.transaction_id;
 END IF;
 SELECT * INTO event FROM transactions WHERE id = tx_id;
 SELECT count(*), COALESCE(sum(CASE WHEN side='DEBIT' THEN amount ELSE -amount END),0)
 INTO n, net FROM ledger_entries WHERE transaction_id = tx_id;
 IF n <> 2 OR net <> 0 OR EXISTS (SELECT 1 FROM ledger_entries WHERE transaction_id=tx_id AND amount<>event.amount) THEN
  RAISE EXCEPTION 'Transaction must have two equal balanced postings' USING ERRCODE='23514';
 END IF;
 SELECT gl_account_id INTO debit_gl FROM ledger_entries WHERE transaction_id=tx_id AND side='DEBIT';
 SELECT gl_account_id INTO credit_gl FROM ledger_entries WHERE transaction_id=tx_id AND side='CREDIT';
 IF debit_gl IS DISTINCT FROM (CASE WHEN event.transaction_type='DEPOSIT' THEN (SELECT id FROM gl_accounts WHERE account_code='1000') ELSE (SELECT gl_account_id FROM accounts WHERE id=event.from_account_id) END)
 OR credit_gl IS DISTINCT FROM (CASE WHEN event.transaction_type='WITHDRAWAL' THEN (SELECT id FROM gl_accounts WHERE account_code='1000') ELSE (SELECT gl_account_id FROM accounts WHERE id=event.to_account_id) END) THEN
  RAISE EXCEPTION 'Posting accounts do not match transaction' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER transaction_balanced AFTER INSERT ON transactions DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_postings();
CREATE CONSTRAINT TRIGGER entries_balanced AFTER INSERT ON ledger_entries DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_postings();
CREATE FUNCTION protect_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Financial and audit history is append-only' USING ERRCODE='23514'; END $$;
CREATE TRIGGER immutable_transactions BEFORE UPDATE OR DELETE ON transactions FOR EACH ROW EXECUTE FUNCTION protect_history();
CREATE TRIGGER immutable_entries BEFORE UPDATE OR DELETE ON ledger_entries FOR EACH ROW EXECUTE FUNCTION protect_history();
CREATE TRIGGER immutable_audit BEFORE UPDATE OR DELETE ON audit_logs FOR EACH ROW EXECUTE FUNCTION protect_history();
CREATE FUNCTION audit_account_status() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.status <> NEW.status THEN
  INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,details)
  VALUES (NULLIF(current_setting('ledger.actor_id',true),'')::BIGINT,'ACCOUNT_STATUS','ACCOUNT',NEW.id,OLD.status || ' -> ' || NEW.status);
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER account_status_audit AFTER UPDATE OF status ON accounts FOR EACH ROW EXECUTE FUNCTION audit_account_status();
