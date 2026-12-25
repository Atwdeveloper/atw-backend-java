-- =================================================================================================================
-- V83: payroll corrections (payroll redesign step 2a-1; plan §18 AS).
--
-- Why
--   A saved credit is never updated or worked out again (TRD TR-PAY-01; spec §0.4: "ledgers are append-only;
--   corrections are new rows"; spec §9.5). When a credited day's facts turn out to be wrong (a check-out entered late,
--   a day that should have been Absent, units counted again), the fix is a NEW credit of type CORRECTION that points
--   at the credit it corrects: positive or negative, worth what the day should pay minus what is already posted for
--   it, line by line (plan §18 AS). Step 2a-1 adds this schema and the payroll engine that writes corrections.
--
-- What this does
--   1. payroll_correction: one header per posted correction. It is the audit record (why, who asked, who approved,
--      whether that was the same admin, and the fingerprint of the amounts the approver reviewed) and the idempotency
--      key: one header per attendance approval, so an approval posted twice writes nothing the second time. It is
--      written even when no credit changes, so every approved correction leaves its trail.
--   2. payroll_credit.payroll_correction_id: the header a CORRECTION credit was posted under. A CHECK ties both links
--      (corrects_credit_id from V74, and this one) to the CORRECTION type and to no other type.
--   3. Indexes. "One credit per assignment, day and type" (uq_payroll_credit_app_date_type, V58) now holds for every
--      type but CORRECTION, because a day can be corrected more than once. A plain (assignment, date) index takes
--      over the reads by assignment the old full index served. One correction per header and original, and the
--      corrections of a credit are found by the credit they correct.
--   4. Only a correction may be negative: V74's four sign CHECKs exempt the CORRECTION type. The net CHECK, the
--      deductions CHECK (a correction carries no deductions), the overtime CHECK, the "not its own correction" CHECK
--      and every V79 and V82 CHECK are unchanged.
--   5. Earning lines: an ARREARS line (a correction's difference on one component) always names its component.
--   6. Statutory lines get a line_kind: CALCULATED (worked out by the engine, never negative) or CORRECTION (a
--      correction's difference on one statutory row, either sign). Every existing line is CALCULATED.
--
-- No change to payroll_running_total (it stays at zero or more; the code floors a correction there), payroll_anomaly
-- (it has no list of types; the two new ones, CORRECTION_LIMITED and DEDUCTION_OVER_WALL, fit its VARCHAR(20) and,
-- like every credit-level kind, name their credit as chk_payroll_anomaly_credit_required_for_type requires),
-- payroll_credit_deduction, or the permissions.
--
-- Deploy and rollback: the previous app version, still serving while the new one starts, never writes a correction
-- and doesn't read the new columns. It saves statutory lines without a line_kind, and the column's default makes
-- them CALCULATED, the only kind that version ever works out (the new app always sets the kind itself). So nothing
-- fails while the revisions switch over, and an image from before V83 runs on this schema unchanged.
--
-- Every statement runs inside Flyway's one transaction (no CREATE INDEX CONCURRENTLY or anything else that can't).
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. The correction header
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_correction (
    id                     UUID          PRIMARY KEY,
    -- What asked for the correction. ATTENDANCE: an approved change of a credited day's attendance facts.
    source                 VARCHAR(20)   NOT NULL,
    -- The attendance decision that approved the change. RESTRICT: it is why money moved, so it stays while the header
    -- does. A plain unique constraint (below) allows any number of rows without one, because NULLs are distinct.
    attendance_approval_id UUID          REFERENCES attendance_approval (id) ON DELETE RESTRICT,
    -- The assignment and the day worked that were corrected; every correction credit of the header has the same two.
    vacancy_application_id UUID          NOT NULL REFERENCES vacancy_application (id) ON DELETE RESTRICT,
    credit_date            DATE          NOT NULL,
    -- Why the day was corrected, as the person who asked wrote it.
    reason                 VARCHAR(500)  NOT NULL,
    -- Who asked (the maker) and who approved (the checker). SET NULL is the codebase's convention for admin references
    -- (V78, V82); admins are only ever soft-deleted (AdminUser), so the names stay.
    requested_by_admin_id  UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    approved_by_admin_id   UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    -- The maker approved it themselves (no second approver existed; spec: it is logged as self-approved).
    self_approved          BOOLEAN       NOT NULL,
    -- SHA-256, as 64 lower-case hex digits, of what the approver reviewed; the posting worked it out again under its
    -- locks and found it equal (else nothing was written).
    fingerprint            VARCHAR(64)   NOT NULL,
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by             VARCHAR(100)  DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT        NOT NULL DEFAULT 0,
    -- One header per approval: a repeat of the same approval finds it and posts nothing. Its index serves that lookup.
    CONSTRAINT uq_payroll_correction_attendance_approval UNIQUE (attendance_approval_id),
    CONSTRAINT chk_payroll_correction_source CHECK (source IN ('ATTENDANCE')),
    -- An attendance correction always names the decision that approved it.
    CONSTRAINT chk_payroll_correction_attendance_shape
        CHECK (source <> 'ATTENDANCE' OR attendance_approval_id IS NOT NULL),
    CONSTRAINT chk_payroll_correction_reason_not_blank CHECK (btrim(reason) <> ''),
    CONSTRAINT chk_payroll_correction_fingerprint CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    -- A self-approval names the same admin as maker and checker. Either side may be empty only because that admin
    -- was deleted: ON DELETE SET NULL empties one column at a time, so a strict "same or both empty" rule would refuse
    -- deleting an admin who approved their own correction. The application always names both.
    CONSTRAINT chk_payroll_correction_self_approved
        CHECK (NOT self_approved OR requested_by_admin_id IS NULL OR approved_by_admin_id IS NULL
               OR requested_by_admin_id = approved_by_admin_id)
);

-- The corrections of one assignment's day (and of one assignment: the leading column also serves the foreign key's
-- check when an assignment is deleted).
CREATE INDEX idx_payroll_correction_assignment_date ON payroll_correction (vacancy_application_id, credit_date);

-- ---------------------------------------------------------------------------------------------------------------
-- 2. The credit's link to its header, and the rule for both links
-- ---------------------------------------------------------------------------------------------------------------
-- RESTRICT: a header with credits is money history and is never deleted.
ALTER TABLE payroll_credit ADD COLUMN payroll_correction_id UUID REFERENCES payroll_correction (id) ON DELETE RESTRICT;

-- Nothing has ever written a correction (V74 only made room for one), so no credit can be a CORRECTION or point at
-- another credit yet. If one does, this database ran code that no version ever shipped: stop here rather than let
-- the CHECK below fail on it, and re-seed that database (its dev data may be wiped).
DO $$
BEGIN
    IF EXISTS (SELECT 1
               FROM payroll_credit
               WHERE credit_type = 'CORRECTION' OR corrects_credit_id IS NOT NULL) THEN
        RAISE EXCEPTION 'V83: a payroll credit is already a CORRECTION or already points at another credit, which no released version writes. Re-seed this database.';
    END IF;
END $$;

-- A CORRECTION credit always names the credit it corrects and the header it was posted under; no other credit names
-- either.
ALTER TABLE payroll_credit
    ADD CONSTRAINT chk_payroll_credit_correction_links
        CHECK ((credit_type = 'CORRECTION') = (corrects_credit_id IS NOT NULL)
               AND (credit_type = 'CORRECTION') = (payroll_correction_id IS NOT NULL));

-- ---------------------------------------------------------------------------------------------------------------
-- 3. Indexes
-- ---------------------------------------------------------------------------------------------------------------
-- An original credit is still made at most once per assignment, day and type (the sweep's idempotency key, V58), but
-- a day may be corrected any number of times, so corrections are left out. The same name is kept.
DROP INDEX uq_payroll_credit_app_date_type;
CREATE UNIQUE INDEX uq_payroll_credit_app_date_type ON payroll_credit (vacancy_application_id, credit_date, credit_type)
    WHERE credit_type <> 'CORRECTION';

-- Every read by assignment, which the full index above used to serve and its partial form can't for a query without
-- its predicate: a day's credits and types (the credited-day lock, the sweep, a correction's day chain), the credited
-- days, an assignment's HELD credits (trial release and forfeit) and its PENDING credits (the exit release).
CREATE INDEX idx_payroll_credit_app_date ON payroll_credit (vacancy_application_id, credit_date);

-- One correction credit per header and original: a header corrects each credit of its day at most once.
CREATE UNIQUE INDEX uq_payroll_credit_correction_original ON payroll_credit (payroll_correction_id, corrects_credit_id)
    WHERE credit_type = 'CORRECTION';

-- The corrections of a credit (and the self-reference's check when a credit is deleted). Small: corrections only.
CREATE INDEX idx_payroll_credit_corrects_credit ON payroll_credit (corrects_credit_id)
    WHERE corrects_credit_id IS NOT NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- 4. Only a correction may be negative (same names, re-created with the CORRECTION exemption)
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit
    DROP CONSTRAINT chk_payroll_credit_gross_amount_non_negative,
    DROP CONSTRAINT chk_payroll_credit_statutory_totals_non_negative,
    DROP CONSTRAINT chk_payroll_credit_fund_total_range,
    DROP CONSTRAINT chk_payroll_credit_min_wage_top_up_non_negative;

ALTER TABLE payroll_credit
    ADD CONSTRAINT chk_payroll_credit_gross_amount_non_negative
        CHECK (credit_type = 'CORRECTION' OR gross_amount >= 0),
    ADD CONSTRAINT chk_payroll_credit_statutory_totals_non_negative
        CHECK (credit_type = 'CORRECTION' OR (worker_statutory_total >= 0 AND company_statutory_total >= 0)),
    ADD CONSTRAINT chk_payroll_credit_fund_total_range
        CHECK (credit_type = 'CORRECTION' OR (fund_total >= 0 AND fund_total <= gross_amount)),
    ADD CONSTRAINT chk_payroll_credit_min_wage_top_up_non_negative
        CHECK (credit_type = 'CORRECTION' OR min_wage_top_up >= 0);

-- ---------------------------------------------------------------------------------------------------------------
-- 5. Earning lines: an arrears line names its component (reports total by component, and the unique line key needs
--    one). No arrears line exists yet; if one without a component did, this would stop the migration.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit_earning
    ADD CONSTRAINT chk_payroll_credit_earning_arrears_component
        CHECK (line_kind <> 'ARREARS' OR pay_component_id IS NOT NULL);

-- ---------------------------------------------------------------------------------------------------------------
-- 6. Statutory line kinds. The constant default fills every existing line (a fast, metadata-only change) and stays:
--    the app version before this one saves its lines without a kind while a deploy switches over (see the header).
--    The application always says which kind a line is.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_credit_statutory ADD COLUMN line_kind VARCHAR(20) NOT NULL DEFAULT 'CALCULATED';
ALTER TABLE payroll_credit_statutory
    ADD CONSTRAINT chk_payroll_credit_statutory_line_kind CHECK (line_kind IN ('CALCULATED', 'CORRECTION'));

-- A line the engine worked out is never negative; a correction's difference may be (same name, re-created).
ALTER TABLE payroll_credit_statutory DROP CONSTRAINT chk_payroll_credit_statutory_amounts_non_negative;
ALTER TABLE payroll_credit_statutory
    ADD CONSTRAINT chk_payroll_credit_statutory_amounts_non_negative
        CHECK (line_kind <> 'CALCULATED' OR (base_amount >= 0 AND amount >= 0));
