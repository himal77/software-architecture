-- Wallet ledger + transactional outbox. Every CHECK below is a backstop: application code validates first,
-- but a bug (or a second service writing to the same table) must still be unable to corrupt money.

CREATE TABLE wallet (
    id        bigint        PRIMARY KEY,
    owner     text          NOT NULL,
    kind      text          NOT NULL DEFAULT 'USER' CHECK (kind IN ('USER', 'SYSTEM')),
    currency  char(3)       NOT NULL,
    -- Cached balance, maintained in the same transaction as the ledger rows. It exists so that the invariant
    -- "no overdraft" is a SINGLE-ROW constraint the database can enforce; deriving it from SUM(ledger) would be a
    -- multi-row invariant, which is exactly where write skew lives.
    balance   numeric(20,8) NOT NULL DEFAULT 0,
    -- Optimistic-locking token: bumped by every write, so a stale read-modify-write can be detected.
    version   bigint        NOT NULL DEFAULT 0,
    CONSTRAINT wallet_no_overdraft CHECK (kind = 'SYSTEM' OR balance >= 0)
);

-- Double entry: each transfer writes one negative and one positive row with the same transfer_id (sum = 0).
-- Within ONE currency only; EUR cannot be added to BTC, so cross-currency trades are a different mechanism.
CREATE TABLE ledger_entry (
    id          bigserial     PRIMARY KEY,
    transfer_id uuid          NOT NULL,
    wallet_id   bigint        NOT NULL REFERENCES wallet (id),
    amount      numeric(20,8) NOT NULL CHECK (amount <> 0),
    created_at  timestamptz   NOT NULL DEFAULT now()
);

-- Composite index: equality column first (wallet_id), range/sort column last (created_at).
CREATE INDEX ledger_entry_wallet_created_idx ON ledger_entry (wallet_id, created_at);
CREATE INDEX ledger_entry_transfer_idx ON ledger_entry (transfer_id);

CREATE TABLE outbox (
    id           bigserial   PRIMARY KEY,
    aggregate_id text        NOT NULL,
    event_type   text        NOT NULL,
    payload      jsonb       NOT NULL,
    status       text        NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT')),
    created_at   timestamptz NOT NULL DEFAULT now(),
    sent_at      timestamptz
);

-- Partial index: the table grows forever but the relay only ever looks at the handful of PENDING rows.
-- The index holds ONLY those rows, so it stays tiny and rows leave it as soon as they become SENT.
CREATE INDEX outbox_pending_idx ON outbox (id) WHERE status = 'PENDING';
