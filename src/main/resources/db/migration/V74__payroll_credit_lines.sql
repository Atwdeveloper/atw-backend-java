-- V74: credits on the new engine (payroll redesign step 1f; plan §5, §8.1, §9.5, §13, §14, §18 N and AI).
--
-- What this does
--   1. DESTRUCTIVE clean start (plan §14 "1f clean start", OK'd by the developer on 21 Dec 2026): deletes every
--      payroll credit, its deduction lines, the anomaly worklist and the month closes. All of it is dev and test data
--      worked out by the old engine; the payroll sweep credits every past day again on the new engine. One-time
--      deductions the deleted credits had used are made unused again (applied_at cleared), so the new credits take
--      them. Also deletes the rows of the two settings only the old engine read (default Bonus % and EL %).
--   2. payroll_credit keeps who, which day, which kind of credit, the status and the money totals. It loses the ten
--      fixed pay columns (Basic, HRA, Conveyance, Bonus, EL, the PF/ESIC shares, employer PF, employer ESIC,
--      Gratuity): the line tables in 3 and 4 replace them, so a Pay Structure can have any components.
--      gross_earning becomes gross_amount. New on each credit: the versions it used (vacancy lock period, Pay
--      Structure version, minimum wage rate), a snapshot of the settings and facts, the worker and company
--      statutory totals, the part sent to the funds (Benefits paid into a fund, e.g. Salary Bonus and EL), the
--      minimum-wage top-up, the below-minimum-wage flag, the trial flag, and the credit a correction fixes
--      (corrections are Phase 2). Every total is the sum of the credit's lines, and net = gross − worker statutory −
--      funds − deductions holds exactly. credit_type and status get CHECK lists.
--   3. payroll_credit_earning: one row per earning line the engine paid (each Pay Structure component).
--   4. payroll_credit_statutory: one row per statutory line (EPF, EPS, ESIC, Gratuity ...), with the statutory rate
--      row it used, which also names the law version. Composite keys keep each copied id (Pay Structure version,
--      statutory row) equal to its source's.
--   5. payroll_running_total: what a worker has already paid this month on a statutory row that has a monthly
--      ceiling (Employee PF today), across every company (spec §3.3). Credits lock their worker's rows here.
--   6. statutory_eligibility: a worker's eligibility for a category that has a wage limit (ESIC), decided once per
--      period (spec p.9) and then kept for the whole period.
--   7. The anomaly worklist accepts MISSING_DOB without a credit (a worker-level item, like MISSING_UAN), its credit
--      link becomes RESTRICT (SET NULL clashed with its own CHECK), and an open worker-level item can't be added twice.
--   8. DESTRUCTIVE: drops the old pay component tables (legacy_pay_component and its statutory mapping). V69 moved
--      them aside for the old engine; nothing reads them after this step.

-- ---------------------------------------------------------------------------------------------------------------
-- 1. Clean start. Anomalies first: deleting a credit would set their credit id to NULL, which their CHECK refuses.
-- ---------------------------------------------------------------------------------------------------------------
DELETE FROM payroll_anomaly;
DELETE FROM payroll_credit_deduction;
DELETE FROM payroll_credit;
DELETE FROM payroll_month_close;
UPDATE worker_deduction SET applied_at = NULL WHERE applied_at IS NOT NULL;
DELETE FROM payroll_setting WHERE setting_key IN ('DEFAULT_BONUS_PERCENT', 'DEFAULT_EL_PERCENT');

-- ---------------------------------------------------------------------------------------------------------------
-- 2. payroll_credit on lines. The table is empty now, so the new columns can be NOT NULL without defaults.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit DROP CONSTRAINT chk_payroll_credit_overtime_shape;
ALTER TABLE payroll_credit
    DROP COLUMN basic,
    DROP COLUMN hra,
    DROP COLUMN conveyance,
    DROP COLUMN bonus,
    DROP COLUMN el,
    DROP COLUMN employee_pf,
    DROP COLUMN employee_esic,
    DROP COLUMN employer_pf_total,
    DROP COLUMN employer_esic,
    DROP COLUMN gratuity;
ALTER TABLE payroll_credit RENAME COLUMN gross_earning TO gross_amount;
ALTER TABLE payroll_credit RENAME CONSTRAINT chk_payroll_credit_gross_earning_non_negative
    TO chk_payroll_credit_gross_amount_non_negative;

-- The lock period and its Pay Structure version are one fact: a composite key makes the copied version id always
-- match the period's (the V69 pattern), and Discarding a draft version never has to check payroll_credit.
ALTER TABLE vacancy_pay_structure
    ADD CONSTRAINT uq_vacancy_pay_structure_id_version UNIQUE (id, pay_structure_version_id);

ALTER TABLE payroll_credit
    ADD COLUMN trial                    BOOLEAN        NOT NULL,
    ADD COLUMN vacancy_pay_structure_id UUID           NOT NULL,
    ADD COLUMN pay_structure_version_id UUID           NOT NULL,
    ADD COLUMN minimum_wage_rate_id     UUID           NOT NULL REFERENCES minimum_wage_rate (id) ON DELETE RESTRICT,
    ADD COLUMN worker_statutory_total   NUMERIC(14, 6) NOT NULL,
    ADD COLUMN company_statutory_total  NUMERIC(14, 6) NOT NULL,
    ADD COLUMN fund_total               NUMERIC(14, 6) NOT NULL,
    ADD COLUMN min_wage_top_up          NUMERIC(14, 6) NOT NULL,
    ADD COLUMN below_minimum_wage       BOOLEAN        NOT NULL,
    ADD COLUMN settings_snapshot        JSONB          NOT NULL,
    ADD COLUMN corrects_credit_id       UUID           REFERENCES payroll_credit (id) ON DELETE RESTRICT;

ALTER TABLE payroll_credit
    ADD CONSTRAINT fk_payroll_credit_pay_terms FOREIGN KEY (vacancy_pay_structure_id, pay_structure_version_id)
        REFERENCES vacancy_pay_structure (id, pay_structure_version_id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_payroll_credit_credit_type
        CHECK (credit_type IN ('DAY', 'SALARY_DAY', 'OVERTIME', 'WEEK_OFF_WORK', 'FESTIVAL_WORK', 'CORRECTION')),
    ADD CONSTRAINT chk_payroll_credit_status
        CHECK (status IN ('HELD', 'OPEN', 'EARNINGS_CLOSED', 'PENDING_WALLET_CREDIT', 'FORFEITED')),
    ADD CONSTRAINT chk_payroll_credit_statutory_totals_non_negative
        CHECK (worker_statutory_total >= 0 AND company_statutory_total >= 0),
    ADD CONSTRAINT chk_payroll_credit_fund_total_range CHECK (fund_total >= 0 AND fund_total <= gross_amount),
    -- The totals are the sums of the credit's lines, so the net always adds up exactly (no rounding in subtraction).
    ADD CONSTRAINT chk_payroll_credit_net_adds_up
        CHECK (net_amount = gross_amount - worker_statutory_total - fund_total - total_deductions_applied),
    ADD CONSTRAINT chk_payroll_credit_min_wage_top_up_non_negative CHECK (min_wage_top_up >= 0),
    -- Overtime minutes belong to an overtime credit only, and an overtime credit always has some.
    ADD CONSTRAINT chk_payroll_credit_overtime_minutes
        CHECK ((credit_type = 'OVERTIME') = (overtime_minutes IS NOT NULL)
               AND (overtime_minutes IS NULL OR overtime_minutes > 0)),
    ADD CONSTRAINT chk_payroll_credit_not_its_own_correction
        CHECK (corrects_credit_id IS NULL OR corrects_credit_id <> id);

-- ---------------------------------------------------------------------------------------------------------------
-- 3. Earning lines. Owned by their credit (CASCADE). pay_component_id is empty only for system lines (the Phase 2
--    month-end adjustment and arrears). A component has at most one line of each kind on a credit, plus one Extra
--    Pay part line; the unique key stops a line being saved twice (which would double it on the pay slip) and also
--    serves "lines of a credit". pay_component_id gets its own index because Super Admin deletes unused component
--    identities (Copy, Discard, Delete component), and each delete checks this table.
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_credit_earning (
    id                 UUID           PRIMARY KEY,
    payroll_credit_id  UUID           NOT NULL REFERENCES payroll_credit (id) ON DELETE CASCADE,
    pay_component_id   UUID           REFERENCES pay_component (id) ON DELETE RESTRICT,
    line_kind          VARCHAR(30)    NOT NULL,
    section            VARCHAR(30)    NOT NULL,
    inside_pay_rate    BOOLEAN        NOT NULL,
    extra_pay_part     BOOLEAN        NOT NULL,
    goes_to            VARCHAR(20)    NOT NULL,
    amount             NUMERIC(14, 6) NOT NULL,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by         VARCHAR(100)   DEFAULT 'system',
    updated_by         VARCHAR(100),
    version            BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_credit_earning_line_kind
        CHECK (line_kind IN ('COMPONENT', 'MONTH_END_ADJUSTMENT', 'ARREARS')),
    CONSTRAINT chk_payroll_credit_earning_section CHECK (section IN ('PAY_RATE_BREAKUP', 'BENEFITS', 'EXTRA_PAY')),
    CONSTRAINT chk_payroll_credit_earning_goes_to CHECK (goes_to IN ('WALLET', 'FUND')),
    CONSTRAINT chk_payroll_credit_earning_component_line
        CHECK (line_kind <> 'COMPONENT' OR pay_component_id IS NOT NULL),
    -- Adjustment and arrears lines (Phase 2) may be negative; a component line never is.
    CONSTRAINT chk_payroll_credit_earning_component_amount_non_negative
        CHECK (line_kind <> 'COMPONENT' OR amount >= 0)
);
CREATE UNIQUE INDEX uq_payroll_credit_earning_credit_line
    ON payroll_credit_earning (payroll_credit_id, pay_component_id, extra_pay_part, line_kind);
CREATE INDEX idx_payroll_credit_earning_component ON payroll_credit_earning (pay_component_id);

-- ---------------------------------------------------------------------------------------------------------------
-- 4. Statutory lines. One per statutory row the credit worked out, ₹0 rows included (capped, or moved at an age):
--    the note says why. The rate row names the law version used; a composite key makes the copied statutory row id
--    always match the rate row's. The unique key also serves "lines of a credit".
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE statutory_component_rate
    ADD CONSTRAINT uq_statutory_component_rate_id_component UNIQUE (id, statutory_component_id);

CREATE TABLE payroll_credit_statutory (
    id                           UUID           PRIMARY KEY,
    payroll_credit_id            UUID           NOT NULL REFERENCES payroll_credit (id) ON DELETE CASCADE,
    statutory_component_id       UUID           NOT NULL,
    statutory_component_rate_id  UUID           NOT NULL,
    paid_by                      VARCHAR(20)    NOT NULL,
    base_amount                  NUMERIC(14, 6) NOT NULL,
    amount                       NUMERIC(14, 6) NOT NULL,
    note                         VARCHAR(300),
    created_at                   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at                   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by                   VARCHAR(100)   DEFAULT 'system',
    updated_by                   VARCHAR(100),
    version                      BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_payroll_credit_statutory_credit_component UNIQUE (payroll_credit_id, statutory_component_id),
    CONSTRAINT fk_payroll_credit_statutory_rate FOREIGN KEY (statutory_component_rate_id, statutory_component_id)
        REFERENCES statutory_component_rate (id, statutory_component_id) ON DELETE RESTRICT,
    CONSTRAINT chk_payroll_credit_statutory_paid_by CHECK (paid_by IN ('WORKER', 'COMPANY')),
    CONSTRAINT chk_payroll_credit_statutory_amounts_non_negative CHECK (base_amount >= 0 AND amount >= 0)
);

-- ---------------------------------------------------------------------------------------------------------------
-- 5. Running totals: one row per worker, month and capped statutory row. Created on first use and then locked
--    (SELECT ... FOR UPDATE) by every credit that reads it, so two credits of one worker can never both use the
--    same headroom. HELD (unpaid trial) credits are added only when they are released (plan §18 N).
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_running_total (
    id                      UUID           PRIMARY KEY,
    worker_id               UUID           NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    period_month            DATE           NOT NULL,
    statutory_component_id  UUID           NOT NULL REFERENCES statutory_component (id) ON DELETE RESTRICT,
    base_used               NUMERIC(14, 6) NOT NULL DEFAULT 0,
    amount_used             NUMERIC(14, 6) NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by              VARCHAR(100)   DEFAULT 'system',
    updated_by              VARCHAR(100),
    version                 BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_payroll_running_total_worker_month_component
        UNIQUE (worker_id, period_month, statutory_component_id),
    CONSTRAINT chk_payroll_running_total_period_is_month_start CHECK (EXTRACT(DAY FROM period_month) = 1),
    CONSTRAINT chk_payroll_running_total_amounts_non_negative CHECK (base_used >= 0 AND amount_used >= 0)
);
CREATE INDEX idx_payroll_running_total_component ON payroll_running_total (statutory_component_id);

-- ---------------------------------------------------------------------------------------------------------------
-- 6. Eligibility decided once per period. basis_amount (the wage that decided it) stays empty until the CA confirms
--    which wage decides ESIC eligibility (plan §17 item 3); until then every worker is eligible.
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE statutory_eligibility (
    id                     UUID           PRIMARY KEY,
    worker_id              UUID           NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    statutory_category_id  UUID           NOT NULL REFERENCES statutory_category (id) ON DELETE RESTRICT,
    period_start           DATE           NOT NULL,
    period_end             DATE           NOT NULL,
    eligible               BOOLEAN        NOT NULL,
    decided_on             DATE           NOT NULL,
    basis_amount           NUMERIC(14, 6),
    created_at             TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by             VARCHAR(100)   DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_statutory_eligibility_worker_category_period UNIQUE (worker_id, statutory_category_id, period_start),
    CONSTRAINT chk_statutory_eligibility_period_order CHECK (period_end >= period_start),
    CONSTRAINT chk_statutory_eligibility_decided_in_period CHECK (decided_on BETWEEN period_start AND period_end),
    CONSTRAINT chk_statutory_eligibility_basis_non_negative CHECK (basis_amount IS NULL OR basis_amount >= 0)
);
CREATE INDEX idx_statutory_eligibility_category ON statutory_eligibility (statutory_category_id);

-- ---------------------------------------------------------------------------------------------------------------
-- 7. The anomaly worklist.
--    a) MISSING_DOB is a worker-level anomaly: no credit needed.
--    b) Its credit link was ON DELETE SET NULL, which its own CHECK refuses for credit-level anomalies, so deleting
--       such a credit always failed. Credits are never deleted by the app; RESTRICT says so plainly (wipes and tests
--       delete anomalies first).
--    c) A worker-level anomaly is raised once while it is open: two credits at the same moment can't both add it.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_anomaly DROP CONSTRAINT chk_payroll_anomaly_credit_required_for_type;
ALTER TABLE payroll_anomaly ADD CONSTRAINT chk_payroll_anomaly_credit_required_for_type
    CHECK (anomaly_type IN ('MISSING_UAN', 'MISSING_ESIC', 'MISSING_DOB') OR payroll_credit_id IS NOT NULL);
ALTER TABLE payroll_anomaly
    DROP CONSTRAINT payroll_anomaly_payroll_credit_id_fkey,
    ADD CONSTRAINT fk_payroll_anomaly_payroll_credit FOREIGN KEY (payroll_credit_id)
        REFERENCES payroll_credit (id) ON DELETE RESTRICT;
CREATE UNIQUE INDEX uq_payroll_anomaly_open_worker_level ON payroll_anomaly (worker_id, anomaly_type)
    WHERE resolved = FALSE AND payroll_credit_id IS NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- 8. The old pay component tables (mapping first: it references the components).
-- ---------------------------------------------------------------------------------------------------------------
DROP TABLE legacy_pay_component_statutory_mapping;
DROP TABLE legacy_pay_component;
