ALTER TABLE transactions ADD COLUMN reversal_of BIGINT UNIQUE REFERENCES transactions(id);
ALTER TABLE transactions DROP CONSTRAINT transactions_transaction_type_check;
ALTER TABLE transactions DROP CONSTRAINT transactions_check;
ALTER TABLE transactions ADD CONSTRAINT transaction_type_allowed
    CHECK (transaction_type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER', 'REVERSAL'));
ALTER TABLE transactions ADD CONSTRAINT transaction_account_shape CHECK (
    (transaction_type = 'DEPOSIT' AND from_account_id IS NULL AND to_account_id IS NOT NULL)
 OR (transaction_type = 'WITHDRAWAL' AND from_account_id IS NOT NULL AND to_account_id IS NULL)
 OR (transaction_type = 'TRANSFER' AND from_account_id IS NOT NULL AND to_account_id IS NOT NULL AND from_account_id <> to_account_id)
 OR (transaction_type = 'REVERSAL' AND (from_account_id IS NOT NULL OR to_account_id IS NOT NULL)
     AND (from_account_id IS NULL OR to_account_id IS NULL OR from_account_id <> to_account_id))
);
ALTER TABLE transactions ADD CONSTRAINT reversal_reference_required
    CHECK ((transaction_type = 'REVERSAL') = (reversal_of IS NOT NULL));

-- A correction is a new event with exactly the opposite postings. Original history stays immutable.
CREATE OR REPLACE FUNCTION verify_postings() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    tx_id BIGINT;
    n INT;
    net NUMERIC;
    debit_gl BIGINT;
    credit_gl BIGINT;
    event transactions%ROWTYPE;
    original transactions%ROWTYPE;
BEGIN
    IF TG_TABLE_NAME = 'transactions' THEN tx_id := NEW.id;
    ELSE tx_id := NEW.transaction_id;
    END IF;
    SELECT * INTO event FROM transactions WHERE id = tx_id;
    SELECT count(*), COALESCE(sum(CASE WHEN side='DEBIT' THEN amount ELSE -amount END),0)
      INTO n, net FROM ledger_entries WHERE transaction_id = tx_id;
    IF n <> 2 OR net <> 0 OR EXISTS (
        SELECT 1 FROM ledger_entries WHERE transaction_id=tx_id AND amount<>event.amount
    ) THEN
        RAISE EXCEPTION 'Transaction must have two equal balanced postings' USING ERRCODE='23514';
    END IF;

    IF event.transaction_type = 'REVERSAL' THEN
        SELECT * INTO original FROM transactions WHERE id=event.reversal_of;
        IF original.id IS NULL OR original.transaction_type='REVERSAL' OR original.amount<>event.amount
           OR event.from_account_id IS DISTINCT FROM original.to_account_id
           OR event.to_account_id IS DISTINCT FROM original.from_account_id
           OR NOT EXISTS (SELECT 1 FROM users WHERE id=event.created_by AND role='MANAGER' AND enabled) THEN
            RAISE EXCEPTION 'Invalid reversal event' USING ERRCODE='23514';
        END IF;
        IF EXISTS (
            SELECT 1 FROM ledger_entries e WHERE e.transaction_id=tx_id AND NOT EXISTS (
                SELECT 1 FROM ledger_entries o WHERE o.transaction_id=original.id
                  AND o.gl_account_id=e.gl_account_id AND o.side<>e.side AND o.amount=e.amount
            )
        ) THEN
            RAISE EXCEPTION 'Reversal must exactly offset original postings' USING ERRCODE='23514';
        END IF;
    ELSE
        SELECT gl_account_id INTO debit_gl FROM ledger_entries WHERE transaction_id=tx_id AND side='DEBIT';
        SELECT gl_account_id INTO credit_gl FROM ledger_entries WHERE transaction_id=tx_id AND side='CREDIT';
        IF debit_gl IS DISTINCT FROM (CASE WHEN event.transaction_type='DEPOSIT'
               THEN (SELECT id FROM gl_accounts WHERE account_code='1000')
               ELSE (SELECT gl_account_id FROM accounts WHERE id=event.from_account_id) END)
        OR credit_gl IS DISTINCT FROM (CASE WHEN event.transaction_type='WITHDRAWAL'
               THEN (SELECT id FROM gl_accounts WHERE account_code='1000')
               ELSE (SELECT gl_account_id FROM accounts WHERE id=event.to_account_id) END) THEN
            RAISE EXCEPTION 'Posting accounts do not match transaction' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END $$;
