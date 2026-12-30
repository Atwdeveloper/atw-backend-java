-- =================================================================================================================
-- V99: the wallet, v1 (wallet v1 plan, slices 1 and 2; owner decisions of 29 and 30 Dec 2026).
--
-- Why
--   A worker's Earnings show the pay payroll has credited them, and an admin can withdraw it for the worker (there is
--   no worker login yet). Finance pays each withdrawal by hand in the bank portal and records the bank's reference
--   (UTR). The wallet keeps no copy of pay: Released, Pending and Trial pay are read from payroll's credits every
--   time, through payroll's read API, and the wallet stores only the withdrawals and its own settings. So Available =
--   Released pay - the withdrawals on the way (REQUESTED, PROCESSING) - the withdrawals paid (PAID).
--   Because of that, any future migration that deletes payroll_credit rows (a clean start, dev only, and only with
--   the owner's approval) must delete wallet_withdrawal in the same migration, or every worker's Available goes wrong.
--
-- What
--   1. wallet_withdrawal_reference_seq: the number in each withdrawal's reference (WDR0000001, WDR0000002, ...). The
--      application formats it; the bank remark carries it.
--   2. wallet_withdrawal: one withdrawal from a worker's Earnings, from the request until it is paid or closed. It
--      keeps the amount, the charge and what the bank gets, frozen when it is requested; a copy of the worker's bank
--      details at that moment (the account number encrypted by the application); and who did each step, when and
--      why. A worker has at most one open (REQUESTED or PROCESSING) withdrawal. The admin who requested a withdrawal
--      can't take it to the bank, mark it paid, failed or returned, or reject it (two-person rule, a Super Admin
--      too); anyone allowed may cancel it, the requester included.
--   3. wallet_setting: the wallet's dated settings, the same model as payroll_setting. A change is a new row from
--      tomorrow or later (India time) with a reason; rows are never edited; only a future row can be cancelled (kept
--      as CANCELLED for the history, which frees its date). Starting values from 01-Jan-2026: a minimum withdrawal of
--      1.00 rupee (no real minimum until an admin sets one), 4 free withdrawals a month and no charge after them.
--      Unlike payroll_setting, whose keys no CHECK lists (V70), a CHECK here names each key with its hard floor (a
--      minimum above 0, a whole count of at least 0, a charge of at least 0). That is on purpose: these values move
--      money, so the database keeps the floors, while the upper limits are policy and live in the Java enum
--      WalletSettingKey, so changing one needs no migration. Adding a key later means dropping and re-adding
--      chk_wallet_setting_value with the new key in it (the V97 pattern).
--   4. Three permissions, granted to no role (Super Admin passes every check): wallet.view, wallet.withdraw and
--      wallet.payout. A full bank account number is shown only with the existing workers.view_bank_details. Changing
--      a wallet setting is Super Admin only, checked in code.
--
-- Safe on existing data: a new sequence, two new tables, their seed rows and three permission rows; nothing that
-- exists changes. Roll forward only: an image older than V99 still starts (Hibernate's schema validation ignores the
-- new tables), it just has no wallet.
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. The withdrawal reference number
-- ---------------------------------------------------------------------------------------------------------------
CREATE SEQUENCE wallet_withdrawal_reference_seq START WITH 1 INCREMENT BY 1;

-- ---------------------------------------------------------------------------------------------------------------
-- 2. wallet_withdrawal
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE wallet_withdrawal (
    id                      UUID           PRIMARY KEY,
    reference_number        VARCHAR(20)    NOT NULL,
    -- RESTRICT: a worker with money history is never deleted (workers are soft-deleted).
    worker_id               UUID           NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    amount                  NUMERIC(14, 2) NOT NULL,
    charge_amount           NUMERIC(14, 2) NOT NULL,
    bank_amount             NUMERIC(14, 2) NOT NULL,
    month_sequence          INTEGER        NOT NULL,
    free_count_at_request   INTEGER        NOT NULL,
    status                  VARCHAR(20)    NOT NULL,
    requested_via           VARCHAR(20)    NOT NULL,
    payout_method           VARCHAR(20)    NOT NULL,
    bank_account_number     VARCHAR(255)   NOT NULL,
    bank_account_last4      VARCHAR(4)     NOT NULL,
    bank_ifsc               VARCHAR(15)    NOT NULL,
    bank_holder_name        VARCHAR(150)   NOT NULL,
    bank_name               VARCHAR(150),
    -- RESTRICT like a deduction's maker (V55): admins are soft-deleted, so this never blocks a delete.
    requested_by_admin_id   UUID           REFERENCES admin_user (id) ON DELETE RESTRICT,
    requested_at            TIMESTAMPTZ    NOT NULL,
    processing_by_admin_id  UUID           REFERENCES admin_user (id) ON DELETE SET NULL,
    processing_at           TIMESTAMPTZ,
    paid_by_admin_id        UUID           REFERENCES admin_user (id) ON DELETE SET NULL,
    paid_at                 TIMESTAMPTZ,
    utr                     VARCHAR(30),
    closed_by_admin_id      UUID           REFERENCES admin_user (id) ON DELETE SET NULL,
    closed_at               TIMESTAMPTZ,
    close_reason            VARCHAR(500),
    created_at              TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by              VARCHAR(100)   DEFAULT 'system',
    updated_by              VARCHAR(100),
    version                 BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_wallet_withdrawal_reference UNIQUE (reference_number),
    CONSTRAINT uq_wallet_withdrawal_utr UNIQUE (utr),
    CONSTRAINT chk_wallet_withdrawal_amount CHECK (amount > 0),
    CONSTRAINT chk_wallet_withdrawal_charge CHECK (charge_amount >= 0),
    CONSTRAINT chk_wallet_withdrawal_bank_amount CHECK (bank_amount > 0 AND bank_amount = amount - charge_amount),
    CONSTRAINT chk_wallet_withdrawal_month_sequence CHECK (month_sequence >= 1),
    CONSTRAINT chk_wallet_withdrawal_free_count CHECK (free_count_at_request >= 0),
    CONSTRAINT chk_wallet_withdrawal_status CHECK (status IN
        ('REQUESTED', 'PROCESSING', 'PAID', 'FAILED', 'RETURNED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT chk_wallet_withdrawal_requested_via CHECK (requested_via IN ('ADMIN')),
    CONSTRAINT chk_wallet_withdrawal_payout_method CHECK (payout_method IN ('MANUAL')),
    CONSTRAINT chk_wallet_withdrawal_admin_requester CHECK (requested_via <> 'ADMIN' OR requested_by_admin_id IS NOT NULL),
    CONSTRAINT chk_wallet_withdrawal_last4 CHECK (char_length(bank_account_last4) BETWEEN 1 AND 4),
    CONSTRAINT chk_wallet_withdrawal_ifsc CHECK (btrim(bank_ifsc) <> ''),
    CONSTRAINT chk_wallet_withdrawal_holder CHECK (btrim(bank_holder_name) <> ''),
    CONSTRAINT chk_wallet_withdrawal_utr_format CHECK (utr IS NULL OR utr ~ '^[A-Z0-9]{6,30}$'),
    CONSTRAINT chk_wallet_withdrawal_processing_at CHECK
        ((processing_at IS NOT NULL) = (status IN ('PROCESSING', 'PAID', 'FAILED', 'RETURNED'))),
    CONSTRAINT chk_wallet_withdrawal_paid_at CHECK ((paid_at IS NOT NULL) = (status IN ('PAID', 'RETURNED'))),
    CONSTRAINT chk_wallet_withdrawal_utr_when_paid CHECK ((utr IS NOT NULL) = (status IN ('PAID', 'RETURNED'))),
    CONSTRAINT chk_wallet_withdrawal_closed_at CHECK
        ((closed_at IS NOT NULL) = (status IN ('FAILED', 'RETURNED', 'REJECTED', 'CANCELLED'))),
    CONSTRAINT chk_wallet_withdrawal_close_reason CHECK
        (status NOT IN ('FAILED', 'RETURNED', 'REJECTED') OR (close_reason IS NOT NULL AND btrim(close_reason) <> '')),
    -- Two-person rule backstop (the service refuses first with SAME_ADMIN_NOT_ALLOWED).
    CONSTRAINT chk_wallet_withdrawal_processing_not_requester CHECK
        (processing_by_admin_id IS NULL OR requested_by_admin_id IS NULL OR processing_by_admin_id <> requested_by_admin_id),
    CONSTRAINT chk_wallet_withdrawal_paid_not_requester CHECK
        (paid_by_admin_id IS NULL OR requested_by_admin_id IS NULL OR paid_by_admin_id <> requested_by_admin_id),
    CONSTRAINT chk_wallet_withdrawal_closed_not_requester CHECK
        (status = 'CANCELLED' OR closed_by_admin_id IS NULL OR requested_by_admin_id IS NULL
         OR closed_by_admin_id <> requested_by_admin_id)
);
-- One open withdrawal per worker (also stops a double tap).
CREATE UNIQUE INDEX uq_wallet_withdrawal_open_per_worker ON wallet_withdrawal (worker_id)
    WHERE status IN ('REQUESTED', 'PROCESSING');
-- The worker's history, monthly free count and balance sums.
CREATE INDEX idx_wallet_withdrawal_worker_requested ON wallet_withdrawal (worker_id, requested_at);
-- The finance queue.
CREATE INDEX idx_wallet_withdrawal_status_requested ON wallet_withdrawal (status, requested_at);

COMMENT ON TABLE wallet_withdrawal IS
    'One withdrawal from a worker''s Earnings (wallet v1): asked for by an admin for the worker, paid by hand by '
    'finance. REQUESTED -> PROCESSING -> PAID (-> RETURNED); REQUESTED -> REJECTED or CANCELLED; PROCESSING -> FAILED. '
    'The wallet keeps no copy of pay: Available = Released pay (read from payroll_credit) - the REQUESTED and '
    'PROCESSING amounts - the PAID amounts. A migration that deletes payroll_credit rows must delete these rows too.';
COMMENT ON COLUMN wallet_withdrawal.amount IS
    'What leaves the worker''s Available, the charge included. FAILED, RETURNED, REJECTED and CANCELLED give all of '
    'it back.';
COMMENT ON COLUMN wallet_withdrawal.charge_amount IS
    'The charge for a withdrawal past the month''s free ones (EXTRA_WITHDRAWAL_CHARGE on the request date), taken '
    'out of amount; 0.00 for a free one.';
COMMENT ON COLUMN wallet_withdrawal.bank_amount IS
    'What the bank sends to the worker: amount - charge_amount, always above 0.';
COMMENT ON COLUMN wallet_withdrawal.month_sequence IS
    'Which withdrawal of the worker''s calendar month (India time) this was when it was requested: the REQUESTED, '
    'PROCESSING and PAID ones already in that month, plus 1. Not unique: a cancelled one frees its place.';
COMMENT ON COLUMN wallet_withdrawal.free_count_at_request IS
    'FREE_WITHDRAWALS_PER_MONTH on the request date, frozen with the row, so a later settings change never rewrites '
    'what a withdrawal cost.';
COMMENT ON COLUMN wallet_withdrawal.requested_via IS
    'Who asked for it: ADMIN, an admin for the worker (the only way in v1). The worker app will add its own value.';
COMMENT ON COLUMN wallet_withdrawal.payout_method IS
    'How the money is sent: MANUAL, finance pays in the bank portal and records the UTR (the only way in v1). A payout '
    'provider will add its own value.';
COMMENT ON COLUMN wallet_withdrawal.bank_account_number IS
    'The worker''s account number when the withdrawal was requested, encrypted by the application with the worker '
    'PII key (as worker_bank_detail.account_number). Never stored in clear text; bank_account_last4 is for lists.';
COMMENT ON COLUMN wallet_withdrawal.utr IS
    'The bank''s reference for the payment (capital letters and digits only), recorded when it is marked paid. Unique.';

-- ---------------------------------------------------------------------------------------------------------------
-- 3. wallet_setting
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE wallet_setting (
    id              UUID           PRIMARY KEY,
    setting_key     VARCHAR(40)    NOT NULL,
    setting_value   NUMERIC(14, 2) NOT NULL,
    effective_from  DATE           NOT NULL,
    status          VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE',
    reason          VARCHAR(500)   NOT NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      VARCHAR(100)   DEFAULT 'system',
    updated_by      VARCHAR(100),
    version         BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT chk_wallet_setting_status CHECK (status IN ('ACTIVE', 'CANCELLED')),
    CONSTRAINT chk_wallet_setting_reason CHECK (btrim(reason) <> ''),
    -- One line per key, so an unknown key is refused too. Hard floors only: the upper limits live in WalletSettingKey.
    CONSTRAINT chk_wallet_setting_value CHECK (
           (setting_key = 'MIN_WITHDRAWAL_AMOUNT' AND setting_value > 0)
        OR (setting_key = 'FREE_WITHDRAWALS_PER_MONTH' AND setting_value >= 0 AND setting_value = trunc(setting_value))
        OR (setting_key = 'EXTRA_WITHDRAWAL_CHARGE' AND setting_value >= 0))
);
-- One live value per key and date (a cancelled row frees its date); setting_key leads, so "the value on a date" uses it.
CREATE UNIQUE INDEX uq_wallet_setting_key_effective_active ON wallet_setting (setting_key, effective_from)
    WHERE status = 'ACTIVE';

COMMENT ON TABLE wallet_setting IS
    'The wallet''s dated settings (wallet v1): a change is a new row from tomorrow or later (India time) with a reason; '
    'rows are never edited; only a future row can be cancelled (CANCELLED, kept for the history, frees its date). '
    'The CHECK keeps hard floors only; the upper limits live in the Java enum WalletSettingKey.';
COMMENT ON COLUMN wallet_setting.setting_value IS
    'Rupees with up to 2 decimals for MIN_WITHDRAWAL_AMOUNT and EXTRA_WITHDRAWAL_CHARGE; a whole number for '
    'FREE_WITHDRAWALS_PER_MONTH.';

-- The starting values, in force from 01-Jan-2026 (the date every payroll setting starts).
INSERT INTO wallet_setting (id, setting_key, setting_value, effective_from, status, reason,
                            created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'MIN_WITHDRAWAL_AMOUNT',      1.00, DATE '2026-01-01', 'ACTIVE',
        'Starting value (wallet v1 plan §6): no real minimum until an admin sets one', now(), now(), 'system', 0),
    (gen_random_uuid(), 'FREE_WITHDRAWALS_PER_MONTH', 4,    DATE '2026-01-01', 'ACTIVE',
        'Starting value (wallet v1 plan §6, owner decision of 29 Dec 2026)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'EXTRA_WITHDRAWAL_CHARGE',    0.00, DATE '2026-01-01', 'ACTIVE',
        'Starting value (wallet v1 plan §6, owner decision of 29 Dec 2026)', now(), now(), 'system', 0);

-- ---------------------------------------------------------------------------------------------------------------
-- 4. Permissions (granted to no role)
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'wallet.view', 'wallet', 'view', 'View worker earnings, withdrawals and wallet settings'),
    (gen_random_uuid(), 'wallet.withdraw', 'wallet', 'withdraw', 'Request or cancel a withdrawal for a worker'),
    (gen_random_uuid(), 'wallet.payout', 'wallet', 'payout',
     'Pay withdrawals: take to the bank, mark paid, failed or returned, reject');
