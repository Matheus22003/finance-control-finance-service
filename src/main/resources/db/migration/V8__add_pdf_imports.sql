CREATE TABLE finance_pdf_imports (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL,
    source_key VARCHAR(64) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    payload TEXT NOT NULL,
    CONSTRAINT uq_finance_pdf_import_source UNIQUE (owner_user_id, source_key)
);

CREATE INDEX ix_finance_pdf_import_expiry ON finance_pdf_imports (expires_at);
