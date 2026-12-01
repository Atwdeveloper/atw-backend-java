-- V53__attendance.sql
-- CORE of the new "attendance" module: the attendance table itself (online check-in/check-out capture,
-- grace/late-arrival/overtime computation, absence derivation) and attendance_setting (company-level grace
-- window + per-condition approval-routing mode).
--
-- SHARED SCHEMA CONTRACT: a SEPARATE, concurrently-written migration (V54, by a different agent building
-- manual-attendance/forgotten-checkout/leave/reports in this same module) ALTERs the `attendance` table
-- created here with two more columns (check_out_prefilled/is_bulk_entry) once this migration has run -
-- Flyway's own version ordering guarantees V53 always applies first. Both agents were handed this table's
-- column set identically so the two migrations compose correctly. The two agents independently wrote two
-- separate @Entity classes over this one table (online-punch vs. manual/leave) - since reconciled into a
-- single in.anytimework.atwbackend.attendance.domain.Attendance entity/repository (see that class's own
-- Javadoc); this migration's table shape is unchanged by that reconciliation.
--
-- IMPORTANT, discovered only after V54 was already written (read directly, not guessed at) by the time
-- this migration was finished: V54 already seeds 'attendance.view' (plus 'attendance.manual_entry'/
-- 'attendance.approve'/'attendance.mark_forgotten_checkout') under the SAME module 'attendance'. This
-- migration therefore does NOT re-insert 'attendance.view' (that would violate admin_permission's own
-- uniqueness the moment V54 tried to insert it again) - it adds only the ONE new code this round's own
-- endpoints need, 'attendance.record', and this module's GET endpoints simply reuse V54's already-seeded
-- 'attendance.view' instead of re-declaring it. Flagging this for the developer to confirm explicitly,
-- since the task text that prompted this round assumed (reasonably, written before either side could see
-- the other's work) that 'attendance.view' was still this migration's own to seed.

-- ---------------------------------------------------------------------------
-- 1. payroll_rate - 3 new admin-configurable constants this module's grace-window setting needs
-- ---------------------------------------------------------------------------
-- GRACE_PERIOD_DEFAULT_MINUTES/MIN_MINUTES/MAX_MINUTES: reuses the existing, already-effective-dated
-- payroll_rate mechanism (PayrollRateLookupService) rather than inventing a second one - PayrollRateType's
-- own Javadoc already anticipated "the handful of plain counts payroll/attendance formulas need" (see
-- TRIAL_MAX_DAYS_SALARY/TRIAL_MAX_HOURS_OTHER/AUTO_EXIT_ABSENCE_DAYS, seeded by V49 specifically for this
-- module's later use). 30/0/60 are operational-policy defaults (not a statutory figure that could be
-- wrong) matching the governing spec's own "grace 30 min" worked example - a reasonable starting point,
-- not a guessed compliance number, but still flagged for explicit developer confirmation since it directly
-- shapes every company's default pay-adjacent behavior.
--
-- GRACE_PERIOD_MIN_MINUTES is a genuinely legitimate ZERO ("no grace period" is a valid, strict company
-- configuration) - but V49's chk_payroll_rate_value_positive requires every payroll_rate row's rate_value
-- to be strictly positive (correct for every rate type that table has held until now: wage rates, PF/ESI/
-- gratuity percentages, trial/auto-exit day counts - none of which should ever legitimately be zero).
-- Rather than weaken that constraint for every existing/future rate type, it is narrowed here to the one
-- rate_type that actually needs zero, via a targeted DROP+ADD (V49 itself is an already-applied, committed
-- migration and must never be edited in place - see this codebase's own Flyway-checksum-mismatch lesson).
ALTER TABLE payroll_rate DROP CONSTRAINT chk_payroll_rate_value_positive;
ALTER TABLE payroll_rate ADD CONSTRAINT chk_payroll_rate_value_positive
    CHECK (rate_value > 0 OR rate_type = 'GRACE_PERIOD_MIN_MINUTES');

INSERT INTO payroll_rate (id, rate_type, rate_value, effective_from, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'GRACE_PERIOD_DEFAULT_MINUTES', 30.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'GRACE_PERIOD_MIN_MINUTES',       0.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'GRACE_PERIOD_MAX_MINUTES',      60.0000, DATE '2026-01-01', 'ACTIVE', now(), now(), 'system', 0);

-- ---------------------------------------------------------------------------
-- 2. attendance - one calendar day's attendance fact for one vacancy_application (worker assignment)
-- ---------------------------------------------------------------------------
-- No soft delete (an attendance fact, once recorded, is never deleted by any code in this module - a
-- correction is a future adjustment-log concern, not this table's own). UNIQUE(vacancy_application_id,
-- attendance_date) is the structural expression of "one calendar day = one attendance record" - the single
-- most important invariant in this table.
--
-- check_in_mock_location/check_out_mock_location are NOT NULL DEFAULT FALSE (unlike their sibling GPS/
-- face columns, which are genuinely nullable) - a boolean flag safely defaults to "not flagged as mock"
-- when nothing else is known, unlike latitude/longitude (where NULL vs 0 are meaningfully different - 0,0
-- is a real place) or the face-verification columns (meaningfully absent for a SYSTEM_DERIVED row with no
-- punch at all).
--
-- approval_reason/approval_status/entry_method/status are plain VARCHAR with no CHECK enumerating their
-- values - consistent with this schema's standing convention for every other enum-backed status column
-- (the Java enum is the sole source of truth, not the DB - see V45/V52's own comments) - deliberately so
-- here too, since the concurrently-built V54 migration may add further ApprovalReason-adjacent context to
-- this same module later without ever needing to touch this CHECK.
CREATE TABLE attendance (
    id                     UUID             PRIMARY KEY,
    vacancy_application_id UUID             NOT NULL REFERENCES vacancy_application (id) ON DELETE RESTRICT,
    attendance_date        DATE             NOT NULL,
    status                 VARCHAR(20)      NOT NULL,
    entry_method           VARCHAR(20)      NOT NULL,
    check_in_at            TIMESTAMPTZ,
    check_in_latitude      DOUBLE PRECISION,
    check_in_longitude     DOUBLE PRECISION,
    check_in_mock_location BOOLEAN          NOT NULL DEFAULT FALSE,
    check_in_device_id     VARCHAR(255),
    check_in_face_verified BOOLEAN,
    check_in_face_score    DOUBLE PRECISION,
    check_out_at              TIMESTAMPTZ,
    check_out_latitude        DOUBLE PRECISION,
    check_out_longitude       DOUBLE PRECISION,
    check_out_mock_location   BOOLEAN       NOT NULL DEFAULT FALSE,
    check_out_device_id       VARCHAR(255),
    check_out_face_verified   BOOLEAN,
    check_out_face_score      DOUBLE PRECISION,
    overtime_minutes          INT,
    approval_status           VARCHAR(20)   NOT NULL DEFAULT 'NOT_REQUIRED',
    approval_reason           VARCHAR(30),
    approved_by_admin_id      UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    approved_at               TIMESTAMPTZ,
    recorded_by_admin_id      UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    created_at                TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by                VARCHAR(100)  DEFAULT 'system',
    updated_by                VARCHAR(100),
    version                   BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_attendance_vacancy_application_date UNIQUE (vacancy_application_id, attendance_date),
    CONSTRAINT chk_attendance_overtime_minutes_non_negative CHECK (overtime_minutes IS NULL OR overtime_minutes >= 0),
    CONSTRAINT chk_attendance_check_in_face_score_range CHECK (check_in_face_score IS NULL OR check_in_face_score BETWEEN -1 AND 1),
    CONSTRAINT chk_attendance_check_out_face_score_range CHECK (check_out_face_score IS NULL OR check_out_face_score BETWEEN -1 AND 1),
    -- Structural guard only: a real check-out can never be timestamped before its own check-in (a
    -- forgotten-checkout's SYSTEM-STAMPED stand-in, written by the concurrently-built V54 module, always
    -- uses the scheduled shift-end, which is likewise never before the check-in that preceded it).
    CONSTRAINT chk_attendance_check_out_not_before_check_in CHECK (check_out_at IS NULL OR check_in_at IS NULL OR check_out_at >= check_in_at),
    -- approval_reason only ever means something once approval_status has moved off its NOT_REQUIRED default.
    CONSTRAINT chk_attendance_approval_reason_requires_approval CHECK (approval_reason IS NULL OR approval_status <> 'NOT_REQUIRED'),
    -- approved_by_admin_id/approved_at are always both-null (nothing decided yet) or both-set (APPROVED/
    -- SELF_APPROVED) together - never one without the other, same structural-pairing style as
    -- chk_vacancy_application_assignment_ended_pair (V52).
    CONSTRAINT chk_attendance_approved_pair CHECK ((approved_at IS NULL) = (approved_by_admin_id IS NULL))
);

-- The task's own minimum requirement: supports "this assignment's most recent N attendance rows ordered by
-- date" (the 3-consecutive-absence auto-exit check's hot-path query). The UNIQUE constraint above already
-- creates an ascending (vacancy_application_id, attendance_date) index Postgres CAN scan backward for this,
-- but an explicit DESC index avoids relying on that - same "don't rely on an incidental index, declare the
-- real hot-path shape" precedent as idx_vacancy_status_history_vacancy_id_created_at (V45).
CREATE INDEX idx_attendance_vacancy_application_id_date_desc ON attendance (vacancy_application_id, attendance_date DESC);

-- Supports the daily attendance listing report (all rows for one date, optionally filtered further) - the
-- other, concurrently-built half of this module's own reporting need.
CREATE INDEX idx_attendance_attendance_date ON attendance (attendance_date);

-- ---------------------------------------------------------------------------
-- 3. attendance_setting - one company's grace window + per-condition approval-routing mode
-- ---------------------------------------------------------------------------
-- JUDGMENT CALL (explicitly asked for, flagging per CLAUDE.md section 9): a LIGHTER effective-dated shape
-- than payroll_rate/payroll_setting's full ACTIVE/INACTIVE versioned history - see
-- in.anytimework.atwbackend.attendance.domain.AttendanceSetting's own class Javadoc for the full reasoning.
-- In short: the only mutation path here (AttendanceSettingService.update) always schedules a change for
-- TOMORROW, computed internally, never an admin-chosen arbitrary date - so there is no "this past entry was
-- a mistake, deactivate it" workflow to support, unlike payroll_rate/payroll_setting's genuinely open-ended
-- admin-entry model. A plain UNIQUE(company_id, effective_from), with no status column, is the simplest
-- shape that still correctly expresses "today's computations keep using what was in force when that day
-- happened, even after a later change is scheduled".
--
-- late_arrival_approval_mode/overtime_approval_mode/week_off_work_approval_mode are each CHECK-constrained
-- to a genuinely fixed, closed two-value domain (AUTO/MANUAL) - unlike attendance's own status/approval_*
-- columns above, this is NOT an open-ended, Java-enum-growing concept (the governing spec describes exactly
-- two modes, structurally, for all three conditions), so a DB CHECK here mirrors payroll_setting's own
-- chk_payroll_setting_value precedent rather than the "no CHECK" convention.
CREATE TABLE attendance_setting (
    id                           UUID          PRIMARY KEY,
    company_id                   UUID          NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    grace_minutes                INT           NOT NULL,
    late_arrival_approval_mode   VARCHAR(10)   NOT NULL DEFAULT 'AUTO',
    overtime_approval_mode       VARCHAR(10)   NOT NULL DEFAULT 'AUTO',
    week_off_work_approval_mode  VARCHAR(10)   NOT NULL DEFAULT 'AUTO',
    effective_from               DATE          NOT NULL,
    created_at                   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at                   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by                   VARCHAR(100)  DEFAULT 'system',
    updated_by                   VARCHAR(100),
    version                      BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_attendance_setting_company_effective UNIQUE (company_id, effective_from),
    CONSTRAINT chk_attendance_setting_grace_minutes_non_negative CHECK (grace_minutes >= 0),
    CONSTRAINT chk_attendance_setting_late_arrival_mode CHECK (late_arrival_approval_mode IN ('AUTO', 'MANUAL')),
    CONSTRAINT chk_attendance_setting_overtime_mode CHECK (overtime_approval_mode IN ('AUTO', 'MANUAL')),
    CONSTRAINT chk_attendance_setting_week_off_work_mode CHECK (week_off_work_approval_mode IN ('AUTO', 'MANUAL'))
);
CREATE INDEX idx_attendance_setting_company_effective_desc ON attendance_setting (company_id, effective_from DESC);

-- ---------------------------------------------------------------------------
-- 4. Permission catalog - ONE new code, module 'attendance' (see this migration's own header comment for
--    why 'attendance.view' is NOT also inserted here)
-- ---------------------------------------------------------------------------
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'attendance.record', 'attendance', 'record', 'Record an online check-in/check-out');
