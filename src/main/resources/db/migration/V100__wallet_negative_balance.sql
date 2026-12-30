-- =================================================================================================================
-- V100: the wallet's list of workers below zero (wallet v1, slice 3; owner decision of 30 Dec 2026).
--
-- Why
--   A worker's Available is Released pay minus their withdrawals. Released pay can go down after part of it was
--   withdrawn: an admin's attendance correction that takes money back is refused when it would leave the worker below
--   zero, but automatic payroll postings are never refused (late-notice arrears, a Salary month-end adjustment,
--   releasing a month or an exit whose pay adds up below zero). Such a worker is recorded here so an admin can see
--   who is below zero without the wallet working out every worker's balance (which would read the whole payroll
--   table). New withdrawals are already refused while Available is below zero; the next pay covers it.
--
-- What
--   wallet_negative_balance: one row per worker while their Available is below zero. Payroll reports a worker after
--   any posting that may have lowered their Released pay; the wallet then reads the balance under the worker's wallet
--   lock and inserts, updates or deletes the row. Opening the worker's wallet and reading the list check the rows
--   again, so a row goes away by itself once the balance is back to zero or more (a later pay, a failed or returned
--   withdrawal, ...). It is derived data, never the source of a balance: the balance is always read live.
--
--   The worker reference cascades on delete, unlike the money tables: the row means nothing without its worker, and
--   workers are only soft-deleted in the application (a hard delete happens only in tests).
--
-- Safe on existing data: one new empty table and its index; nothing that exists changes. Roll forward only: an image
-- older than V100 still starts (Hibernate's schema validation ignores the new table).
-- =================================================================================================================

CREATE TABLE wallet_negative_balance (
    worker_id      UUID           PRIMARY KEY REFERENCES worker (id) ON DELETE CASCADE,
    first_seen_at  TIMESTAMPTZ    NOT NULL,
    last_balance   NUMERIC(14, 2) NOT NULL,
    last_source    VARCHAR(40)    NOT NULL,
    updated_at     TIMESTAMPTZ    NOT NULL,
    CONSTRAINT chk_wallet_negative_balance_below_zero CHECK (last_balance < 0),
    CONSTRAINT chk_wallet_negative_balance_source CHECK (btrim(last_source) <> '')
    -- No CHECK that updated_at >= first_seen_at: the row is written inside payroll postings, and a clock set back must
    -- never make a posting fail over a derived flag.
);
-- The list's default order (longest below zero first); worker_id makes it total.
CREATE INDEX idx_wallet_negative_balance_first_seen ON wallet_negative_balance (first_seen_at, worker_id);

COMMENT ON TABLE wallet_negative_balance IS
    'Workers whose wallet Available is below zero (wallet v1, slice 3): one row per worker while below zero, removed '
    'by itself once the balance is back to zero or more. Derived data: the balance itself is always read live.';
COMMENT ON COLUMN wallet_negative_balance.first_seen_at IS
    'When the worker was first found below zero (this time; a worker who recovers and falls again gets a new row).';
COMMENT ON COLUMN wallet_negative_balance.last_balance IS
    'The Available found at the last check, in rupees (below zero).';
COMMENT ON COLUMN wallet_negative_balance.last_source IS
    'What last reported the worker: a payroll credit type (for example CORRECTION or MONTH_END_ADJUSTMENT), '
    'MONTH_RELEASE, EXIT_RELEASE, or WALLET_CHECK (found when the wallet was read).';
COMMENT ON COLUMN wallet_negative_balance.updated_at IS
    'When last_balance or last_source last changed.';
