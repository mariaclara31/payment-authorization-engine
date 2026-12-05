CREATE TABLE accounts (
    id          UUID           PRIMARY KEY,
    customer_id VARCHAR(255)   NOT NULL,
    balance     NUMERIC(19, 2) NOT NULL,
    version     BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT ck_accounts_balance_non_negative CHECK (balance >= 0)
);

CREATE INDEX ix_accounts_customer_id ON accounts (customer_id);

CREATE TABLE transactions (
    id         UUID           PRIMARY KEY,
    account_id UUID           NOT NULL,
    amount     NUMERIC(19, 2) NOT NULL,
    type       VARCHAR(20)    NOT NULL,
    status     VARCHAR(20)    NOT NULL,
    created_at TIMESTAMPTZ    NOT NULL,
    CONSTRAINT fk_transactions_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT ck_transactions_amount_positive CHECK (amount > 0)
);

CREATE INDEX ix_transactions_account_id ON transactions (account_id);

CREATE TABLE idempotency_keys (
    idempotency_key       VARCHAR(100) PRIMARY KEY,
    request_hash          VARCHAR(64)  NOT NULL,
    result_transaction_id UUID         NOT NULL,
    created_at            TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_idempotency_keys_transaction FOREIGN KEY (result_transaction_id) REFERENCES transactions (id)
);
