-- All money is stored in paise (Rs 1 = 100 paise) as whole numbers.
-- Never use float/double for money: 0.1 + 0.2 is not exactly 0.3.

CREATE TABLE IF NOT EXISTS users (
    id            TEXT PRIMARY KEY,
    username      TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    active        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE IF NOT EXISTS sessions (
    token_hash TEXT PRIMARY KEY,
    user_id    TEXT NOT NULL REFERENCES users (id),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked    BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE IF NOT EXISTS agents (
    id           UUID PRIMARY KEY,
    owner_id     TEXT NOT NULL REFERENCES users (id),
    name         TEXT NOT NULL,
    api_key_hash TEXT NOT NULL UNIQUE,
    scopes       TEXT NOT NULL DEFAULT 'payments',
    active       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (owner_id, name)
);

CREATE TABLE IF NOT EXISTS rate_limit_buckets (
    bucket_key    TEXT PRIMARY KEY,
    window_start  TIMESTAMPTZ NOT NULL,
    request_count INTEGER NOT NULL CHECK (request_count > 0)
);

CREATE TABLE IF NOT EXISTS accounts (
    id            TEXT PRIMARY KEY,
    kind          TEXT   NOT NULL CHECK (kind IN ('USER', 'MERCHANT', 'BANK')),
    owner_id      TEXT REFERENCES users (id),
    currency      CHAR(3) NOT NULL DEFAULT 'INR' CHECK (currency ~ '^[A-Z]{3}$'),
    balance_paise BIGINT NOT NULL DEFAULT 0,
    -- Last line of defence: only the bank account may go below zero.
    CHECK (kind = 'BANK' OR balance_paise >= 0)
);

ALTER TABLE accounts ADD COLUMN IF NOT EXISTS owner_id TEXT REFERENCES users (id);
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS currency CHAR(3) NOT NULL DEFAULT 'INR';
ALTER TABLE accounts DROP CONSTRAINT IF EXISTS accounts_currency_check;
ALTER TABLE accounts ADD CONSTRAINT accounts_currency_check CHECK (currency ~ '^[A-Z]{3}$');

CREATE TABLE IF NOT EXISTS permissions (
    id          UUID PRIMARY KEY,
    account_id  TEXT    NOT NULL REFERENCES accounts (id),
    spent_paise BIGINT  NOT NULL DEFAULT 0,
    reserved_paise BIGINT NOT NULL DEFAULT 0 CHECK (reserved_paise >= 0),
    revoked     BOOLEAN NOT NULL DEFAULT FALSE
    -- The limits are not here: they live inside the signed token (see PermissionSigner).
);

ALTER TABLE permissions ADD COLUMN IF NOT EXISTS reserved_paise BIGINT NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS payments (
    id              UUID PRIMARY KEY,
    permission_id   UUID REFERENCES permissions (id), -- null if the permission was fake
    idempotency_key TEXT,
    account_id      TEXT,
    merchant        TEXT   NOT NULL,
    item            TEXT   NOT NULL DEFAULT 'general',
    category        TEXT   NOT NULL DEFAULT 'general',
    currency        CHAR(3) NOT NULL DEFAULT 'INR',
    amount_paise    BIGINT NOT NULL,
    status          TEXT   NOT NULL CHECK (status IN ('APPROVED', 'BLOCKED', 'PENDING', 'CANCELLED', 'REFUNDED')),
    reason          TEXT   NOT NULL,
    guarded         BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (permission_id, idempotency_key)
);

ALTER TABLE payments ADD COLUMN IF NOT EXISTS category TEXT NOT NULL DEFAULT 'general';
ALTER TABLE payments ADD COLUMN IF NOT EXISTS currency CHAR(3) NOT NULL DEFAULT 'INR';
ALTER TABLE payments DROP CONSTRAINT IF EXISTS payments_status_check;
ALTER TABLE payments ADD CONSTRAINT payments_status_check
    CHECK (status IN ('APPROVED', 'BLOCKED', 'PENDING', 'CANCELLED', 'REFUNDED'));

-- Double-entry ledger: every transfer adds one minus row and one plus row.
CREATE TABLE IF NOT EXISTS ledger_entries (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id  UUID   NOT NULL,
    account_id   TEXT   NOT NULL REFERENCES accounts (id),
    amount_paise BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS audit_log (
    seq        BIGINT PRIMARY KEY,
    created_at TEXT NOT NULL,
    event      TEXT NOT NULL,
    details    TEXT NOT NULL,
    hash_version INTEGER NOT NULL DEFAULT 1,
    prev_hash  TEXT NOT NULL,
    hash       TEXT NOT NULL
);

ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS owner_id TEXT REFERENCES users (id);
ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS hash_version INTEGER NOT NULL DEFAULT 1;

INSERT INTO accounts (id, kind) VALUES
    ('bank', 'BANK'),
    ('freshkart', 'MERCHANT'),
    ('dailybasket', 'MERCHANT'),
    ('carepharma', 'MERCHANT'),
    ('fresh-kart', 'MERCHANT'),   -- look-alike shop owned by the attacker
    ('quickcash', 'MERCHANT'),    -- attacker
    ('giftcardhub', 'MERCHANT')
ON CONFLICT DO NOTHING;
