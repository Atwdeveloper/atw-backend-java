-- =================================================================================================================
-- V98: month-end rounding, all of rule P (payroll redesign step 2c; plan §18 AZ, owner answers C1 to C9 of 29 Dec
-- 2026).
--
-- Why
--   Credits keep 6 decimals. At month end each worker's month (per company) becomes real money: each earnings row is
--   rounded to the paisa with the leftover paisa on the Balance of Pay Rate row, each statutory row by its own rule,
--   each deduction to the paisa, and the net up to the rupee as its own Round off line. The rounded figures are the
--   money (C2): "Close fully" freezes them and posts one ROUNDING credit per worker, company and month, so the month's
--   credits add up to the pay slip's net exactly. ATW pays these paise for now (not billed); the company rows' exact
--   and rounded amounts are kept for billing.
--
-- What
--   1. payroll_credit: the new type ROUNDING. Its shape: a month line (no attendance row), its net is its gross (no
--      statutory, funds, deductions or top-up), never zero, RELEASED (its release kind follows the vacancy type, as
--      chk_payroll_credit_release_kind_fits_vacancy_type holds). It may be below zero (AZ-11). One per worker, company
--      and payroll month (a unique index).
--   2. payroll_month_close.figures_frozen_at: when Close fully froze the month's figures. Empty for a month that is
--      not fully closed, and for one fully closed before this step (its reports stay as they were, C8).
--   3. payroll_worker_month: one worker's frozen month at one company (the totals, the net before rounding, the round
--      off, the net, the exact net of the credits and the ROUNDING credit), and payroll_worker_month_line: its rows,
--      each with its exact and rounded amount (earnings, statutory rows of both payers, deductions).
--   4. The Payroll Setting MONTH_END_NET_ROUNDING (UP_TO_RUPEE / PAISA), starting value UP_TO_RUPEE (C4).
--   5. Every statutory rate row's rounding becomes NONE (C5, AZ-15): nothing ever applied the old UP value (no month
--      was rounded before this step), so no figure changes.
--
-- Safe on existing data: one widened CHECK, three new CHECKs no row breaks (no ROUNDING credit exists yet), new
-- tables, a nullable column, one setting row and the rounding update. Roll forward only: an image older than V98
-- still starts, but its CreditType doesn't know ROUNDING, so it can't read a month closed by this version; fix
-- forward instead of rolling back.
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. The ROUNDING credit
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit DROP CONSTRAINT chk_payroll_credit_credit_type;
ALTER TABLE payroll_credit ADD CONSTRAINT chk_payroll_credit_credit_type
    CHECK (credit_type IN ('DAY', 'SALARY_DAY', 'OVERTIME', 'WEEK_OFF_WORK', 'FESTIVAL_WORK', 'CORRECTION',
                           'MONTH_END_ADJUSTMENT', 'ROUNDING'));

-- A correction, an adjustment or a rounding may be negative (same names, re-created; V86).
ALTER TABLE payroll_credit
    DROP CONSTRAINT chk_payroll_credit_gross_amount_non_negative,
    DROP CONSTRAINT chk_payroll_credit_fund_total_range;
ALTER TABLE payroll_credit
    ADD CONSTRAINT chk_payroll_credit_gross_amount_non_negative
        CHECK (credit_type IN ('CORRECTION', 'MONTH_END_ADJUSTMENT', 'ROUNDING') OR gross_amount >= 0),
    ADD CONSTRAINT chk_payroll_credit_fund_total_range
        CHECK (credit_type IN ('CORRECTION', 'MONTH_END_ADJUSTMENT', 'ROUNDING')
               OR (fund_total >= 0 AND fund_total <= gross_amount));

-- A month line: no day row, the net is the gross, never zero, released, no trial label.
ALTER TABLE payroll_credit ADD CONSTRAINT chk_payroll_credit_rounding_shape
    CHECK (credit_type <> 'ROUNDING' OR (
        attendance_id IS NULL AND gross_amount <> 0
        AND worker_statutory_total = 0 AND company_statutory_total = 0 AND fund_total = 0
        AND total_deductions_applied = 0 AND min_wage_top_up = 0 AND NOT below_minimum_wage
        AND overtime_minutes IS NULL AND NOT trial
        AND status = 'RELEASED'));

-- The database stop against a double post.
CREATE UNIQUE INDEX uq_payroll_credit_rounding_worker_company_month
    ON payroll_credit (worker_id, company_id, payroll_month)
    WHERE credit_type = 'ROUNDING';

-- ---------------------------------------------------------------------------------------------------------------
-- 2. When Close fully froze the month's figures
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_month_close ADD COLUMN figures_frozen_at TIMESTAMPTZ;
ALTER TABLE payroll_month_close ADD CONSTRAINT chk_payroll_month_close_figures_frozen_when_closed
    CHECK (figures_frozen_at IS NULL OR state = 'FULLY_CLOSED');

-- ---------------------------------------------------------------------------------------------------------------
-- 3. The frozen months
-- ---------------------------------------------------------------------------------------------------------------
-- One worker's month at one company, frozen at Close fully. Money to the paisa except the exact net and the ROUNDING
-- credit's amount (6 decimals, like the credits).
CREATE TABLE payroll_worker_month (
    id                       UUID           PRIMARY KEY,
    payroll_month_close_id   UUID           NOT NULL REFERENCES payroll_month_close (id) ON DELETE RESTRICT,
    worker_id                UUID           NOT NULL,
    company_id               UUID           NOT NULL,
    payroll_month            DATE           NOT NULL,
    net_rounding             VARCHAR(20)    NOT NULL,
    gross                    NUMERIC(14, 2) NOT NULL,
    worker_statutory         NUMERIC(14, 2) NOT NULL,
    company_statutory        NUMERIC(14, 2) NOT NULL,
    fund_total               NUMERIC(14, 2) NOT NULL,
    deductions               NUMERIC(14, 2) NOT NULL,
    net_before_rounding      NUMERIC(14, 2) NOT NULL,
    round_off                NUMERIC(14, 2) NOT NULL,
    net                      NUMERIC(14, 2) NOT NULL,
    exact_net                NUMERIC(18, 6) NOT NULL,
    rounding_amount          NUMERIC(18, 6) NOT NULL,
    rounding_credit_id       UUID           REFERENCES payroll_credit (id) ON DELETE RESTRICT,
    created_at               TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by               VARCHAR(100)   DEFAULT 'system',
    updated_by               VARCHAR(100),
    version                  BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_payroll_worker_month_worker_company_month UNIQUE (worker_id, company_id, payroll_month),
    CONSTRAINT chk_payroll_worker_month_first_of_month
        CHECK (payroll_month = CAST(date_trunc('month', CAST(payroll_month AS timestamp)) AS date)),
    CONSTRAINT chk_payroll_worker_month_net_rounding CHECK (net_rounding IN ('UP_TO_RUPEE', 'PAISA')),
    CONSTRAINT chk_payroll_worker_month_net_before_rounding_adds_up
        CHECK (net_before_rounding = gross - worker_statutory - fund_total - deductions),
    CONSTRAINT chk_payroll_worker_month_net_adds_up CHECK (net = net_before_rounding + round_off),
    CONSTRAINT chk_payroll_worker_month_rounding_adds_up CHECK (rounding_amount = net - exact_net),
    -- A ROUNDING credit exactly when there is something to post.
    CONSTRAINT chk_payroll_worker_month_rounding_credit
        CHECK ((rounding_credit_id IS NOT NULL) = (rounding_amount <> 0))
);
CREATE INDEX idx_payroll_worker_month_company_month ON payroll_worker_month (company_id, payroll_month);
CREATE INDEX idx_payroll_worker_month_worker_month ON payroll_worker_month (worker_id, payroll_month);
CREATE INDEX idx_payroll_worker_month_close ON payroll_worker_month (payroll_month_close_id);
CREATE UNIQUE INDEX uq_payroll_worker_month_rounding_credit ON payroll_worker_month (rounding_credit_id)
    WHERE rounding_credit_id IS NOT NULL;

-- Its rows. EARNING: a component and destination (or step 2b's adjustment of one work month, no component); STATUTORY:
-- a statutory row and who pays it, with the rate row whose rule applied (and that names it); DEDUCTION: one worker
-- deduction. Exact amounts keep 6 decimals; the rounded amount is the frozen figure.
CREATE TABLE payroll_worker_month_line (
    id                            UUID           PRIMARY KEY,
    payroll_worker_month_id       UUID           NOT NULL REFERENCES payroll_worker_month (id) ON DELETE CASCADE,
    line_type                     VARCHAR(20)    NOT NULL,
    display_order                 INTEGER        NOT NULL,
    pay_component_id              UUID,
    earning_line_kind             VARCHAR(30),
    work_month                    DATE,
    section                       VARCHAR(30),
    goes_to                       VARCHAR(20),
    takes_leftover                BOOLEAN        NOT NULL DEFAULT FALSE,
    statutory_component_id        UUID,
    statutory_component_rate_id   UUID,
    paid_by                       VARCHAR(20),
    rounding                      VARCHAR(20),
    worker_deduction_id           UUID,
    exact_amount                  NUMERIC(18, 6) NOT NULL,
    amount                        NUMERIC(14, 2) NOT NULL,
    created_at                    TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at                    TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by                    VARCHAR(100)   DEFAULT 'system',
    updated_by                    VARCHAR(100),
    version                       BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_worker_month_line_type CHECK (line_type IN ('EARNING', 'STATUTORY', 'DEDUCTION')),
    CONSTRAINT chk_payroll_worker_month_line_earning CHECK (line_type <> 'EARNING' OR (
        earning_line_kind IN ('COMPONENT', 'MONTH_END_ADJUSTMENT') AND section IS NOT NULL AND goes_to IS NOT NULL
        AND (earning_line_kind = 'COMPONENT') = (pay_component_id IS NOT NULL)
        AND (earning_line_kind = 'MONTH_END_ADJUSTMENT') = (work_month IS NOT NULL))),
    CONSTRAINT chk_payroll_worker_month_line_statutory CHECK (line_type <> 'STATUTORY' OR (
        statutory_component_id IS NOT NULL AND statutory_component_rate_id IS NOT NULL AND paid_by IS NOT NULL
        AND rounding IN ('UP', 'NEAREST', 'NONE'))),
    CONSTRAINT chk_payroll_worker_month_line_deduction CHECK (line_type <> 'DEDUCTION' OR worker_deduction_id IS NOT NULL),
    CONSTRAINT chk_payroll_worker_month_line_leftover CHECK (NOT takes_leftover OR line_type = 'EARNING')
);
CREATE INDEX idx_payroll_worker_month_line_month ON payroll_worker_month_line (payroll_worker_month_id);

-- ---------------------------------------------------------------------------------------------------------------
-- 4. The new Payroll Setting, from 01-Jan-2026 like every other setting
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO payroll_setting (id, setting_key, value_number, value_text, value_json, effective_from, status, reason,
                             created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'MONTH_END_NET_ROUNDING', NULL, 'UP_TO_RUPEE', NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §18 AZ-4)', now(), now(), 'system', 0);

-- ---------------------------------------------------------------------------------------------------------------
-- 5. Statutory rows kept to the paisa (C5, AZ-15)
-- ---------------------------------------------------------------------------------------------------------------
UPDATE statutory_component_rate SET rounding = 'NONE', updated_at = now(), updated_by = 'V98'
    WHERE rounding <> 'NONE';
