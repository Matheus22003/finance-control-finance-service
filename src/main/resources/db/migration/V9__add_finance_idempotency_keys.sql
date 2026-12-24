CREATE TABLE finance_idempotency_keys (
    owner_user_id UUID NOT NULL,
    idempotency_key UUID NOT NULL,
    resource_type VARCHAR(10) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    transaction_id UUID,
    response_status INTEGER,
    response_body TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_finance_idempotency_keys PRIMARY KEY (owner_user_id, idempotency_key),
    CONSTRAINT ck_finance_idempotency_resource_type CHECK (resource_type IN ('INCOME', 'EXPENSE'))
);

CREATE INDEX ix_finance_idempotency_keys_expires_at
    ON finance_idempotency_keys (expires_at);
