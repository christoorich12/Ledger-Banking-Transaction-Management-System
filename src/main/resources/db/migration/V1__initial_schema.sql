CREATE TABLE users (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 username VARCHAR(80) NOT NULL UNIQUE, password_hash VARCHAR(255) NOT NULL,
 role VARCHAR(12) NOT NULL CHECK (role IN ('TELLER','MANAGER','AUDITOR')),
 enabled BOOLEAN NOT NULL DEFAULT TRUE, created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE customers (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 first_name VARCHAR(100) NOT NULL, last_name VARCHAR(100) NOT NULL,
 email VARCHAR(255) NOT NULL UNIQUE CHECK (email = lower(email)), phone VARCHAR(30),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE gl_accounts (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 name VARCHAR(220) NOT NULL, account_code VARCHAR(80) NOT NULL UNIQUE,
 account_class VARCHAR(12) NOT NULL CHECK (account_class IN ('ASSET','LIABILITY'))
);
INSERT INTO gl_accounts (name,account_code,account_class) VALUES ('Bank cash','1000','ASSET');
CREATE SEQUENCE account_number_seq START 1000000001;
CREATE TABLE accounts (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 customer_id BIGINT NOT NULL REFERENCES customers(id),
 gl_account_id BIGINT NOT NULL UNIQUE REFERENCES gl_accounts(id),
 account_number VARCHAR(20) NOT NULL UNIQUE DEFAULT nextval('account_number_seq')::text,
 account_type VARCHAR(12) NOT NULL CHECK (account_type IN ('CHEQUING','SAVINGS')),
 currency CHAR(3) NOT NULL DEFAULT 'CAD' CHECK (currency = 'CAD'),
 status VARCHAR(8) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','FROZEN','CLOSED')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE transactions (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, reference VARCHAR(40) NOT NULL UNIQUE,
 idempotency_key VARCHAR(128) NOT NULL UNIQUE,
 transaction_type VARCHAR(12) NOT NULL CHECK (transaction_type IN ('DEPOSIT','WITHDRAWAL','TRANSFER')),
 amount NUMERIC(19,2) NOT NULL CHECK (amount > 0), description VARCHAR(500) NOT NULL DEFAULT '',
 from_account_id BIGINT REFERENCES accounts(id), to_account_id BIGINT REFERENCES accounts(id),
 created_by BIGINT NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CHECK ((transaction_type = 'DEPOSIT' AND from_account_id IS NULL AND to_account_id IS NOT NULL)
 OR (transaction_type = 'WITHDRAWAL' AND from_account_id IS NOT NULL AND to_account_id IS NULL)
 OR (transaction_type = 'TRANSFER' AND from_account_id IS NOT NULL AND to_account_id IS NOT NULL AND from_account_id <> to_account_id))
);
CREATE TABLE ledger_entries (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 transaction_id BIGINT NOT NULL REFERENCES transactions(id), gl_account_id BIGINT NOT NULL REFERENCES gl_accounts(id),
 side VARCHAR(6) NOT NULL CHECK (side IN ('DEBIT','CREDIT')),
 amount NUMERIC(19,2) NOT NULL CHECK (amount > 0), created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(transaction_id, gl_account_id)
);
CREATE TABLE audit_logs (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, actor_id BIGINT NOT NULL REFERENCES users(id),
 action VARCHAR(80) NOT NULL, entity_type VARCHAR(30) NOT NULL, entity_id BIGINT NOT NULL,
 details VARCHAR(1000) NOT NULL DEFAULT '', created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX accounts_customer_idx ON accounts(customer_id);
CREATE INDEX ledger_gl_idx ON ledger_entries(gl_account_id, id);
CREATE INDEX transactions_date_idx ON transactions(created_at);
CREATE INDEX audit_date_idx ON audit_logs(created_at);
CREATE INDEX customers_name_idx ON customers(lower(last_name), lower(first_name));
