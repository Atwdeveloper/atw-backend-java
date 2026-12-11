-- V63__piece_rate_units_and_trial_hold.sql
-- Closes two of the payroll engine's documented scope gaps (see PayrollCreditService's own Javadoc,
-- "Scope boundary - explicitly deferred this phase", now resolved):
--   1. PIECE_RATE credit generation - needs an admin-recorded, maker-checker-approved units-completed
--      count per day. 5 new nullable columns on `attendance`, below.
--   2. CreditType.TRIAL's Sec 5.5 paid/unpaid-trial rule - a credit earned during an UNPAID trial window
--      is now computed and saved HELD (not immediately payable) until AttendanceService#isTrialPassed
--      resolves one way or the other. This needs NO schema change at all: payroll_credit.status has always
--      been a plain VARCHAR(20) with no CHECK enumerating its values (see V58's own comment - "the Java
--      enum is the sole source of truth, not the DB") - the two new Java enum values (HELD, FORFEITED) are
--      purely additive on the Java side.

-- ---------------------------------------------------------------------------
-- attendance - PIECE_RATE units-completed capture + its own SEPARATE approval track
-- ---------------------------------------------------------------------------
-- Deliberately NOT reusing the existing approval_status/approval_reason pair - that pair is this row's own
-- day-level approval workflow (late-arrival/forgotten-checkout/overtime/manual-entry). A single
-- approval_reason column can only hold one value at a time, so a PIECE_RATE day's units figure needs its
-- own independent approval lane - one that can be pending while the day-level approval is already
-- resolved, or vice versa.
ALTER TABLE attendance
    ADD COLUMN units_completed           NUMERIC(10, 2),
    ADD COLUMN units_recorded_by_admin_id UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    ADD COLUMN units_approval_status      VARCHAR(20),
    ADD COLUMN units_approved_by_admin_id UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    ADD COLUMN units_approved_at          TIMESTAMPTZ;

ALTER TABLE attendance
    ADD CONSTRAINT chk_attendance_units_completed_non_negative CHECK (units_completed IS NULL OR units_completed >= 0),
    -- units_completed/units_recorded_by_admin_id/units_approval_status always move together - either
    -- nothing has been recorded yet (all three null) or a figure has been recorded (all three set).
    ADD CONSTRAINT chk_attendance_units_recorded_consistency CHECK (
        (units_completed IS NULL) = (units_recorded_by_admin_id IS NULL)
        AND (units_completed IS NULL) = (units_approval_status IS NULL)
    ),
    -- units_approved_at/units_approved_by_admin_id are always both-null or both-set together - same
    -- structural-pairing style as chk_attendance_approved_pair (V53).
    ADD CONSTRAINT chk_attendance_units_approved_pair CHECK ((units_approved_at IS NULL) = (units_approved_by_admin_id IS NULL));
