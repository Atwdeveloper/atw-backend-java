-- =================================================================================================================
-- V78: attendance approvals as one row per decision (payroll redesign step 1h-2; plan §18 AL-2, AL-10, AM-12, AN).
--
-- Until now an attendance row held ONE approval (approval_status + approval_reason) and a second one for Piece Rate
-- units. One column pair can hold only one reason, so a late arrival approved before check-out let that day's
-- overtime skip approval (a 22 Dec bug). From here every decision is its own row in attendance_approval:
--
--   subject             what needs deciding                    what Reject does (plan AJ-14, AN-2..AN-4)
--   MANUAL_ENTRY        a day an admin entered by hand          the day becomes Absent (it doesn't count)
--   FORGOTTEN_CHECKOUT  a check-out pre-filled at shift end     can't be rejected: approve it, moving the time earlier
--   LATE_ARRIVAL        a late check-in (company: Manual)       still paid for the time worked; the reason is a flag
--   NORMAL_DAY          any punched day (company: Manual)       still paid for the time worked; the reason is a flag
--   OVERTIME            recorded overtime (company: Manual)     the overtime isn't paid (approve may cut the minutes)
--   WEEK_OFF_WORK       a worked week-off (company: Manual)     the extra week-off pay isn't paid; the hours are
--   UNITS               Piece Rate units (always maker-checker) 0 units paid (approve may lower the count)
--
-- A decided row is never changed. A newer request for the same subject (a re-entry, units entered again) replaces
-- the current one: a still-pending row becomes CANCELLED, a decided one keeps its decision; both get superseded_at.
-- "Current" = superseded_at IS NULL, at most one per (attendance, subject).
--
-- Also: the normal-day Auto/Manual company setting (AJ-12), overtime Manual by default for companies with no row of
-- their own (AJ-11: the Java default; the column default follows), and two Payroll Settings: the earliest check-in
-- (AM-12, 2 hours before the shift start) and the forgotten check-out cut-off (AL-10, 4 hours after the shift end).
--
-- Existing decisions are copied over (local and Azure dev data), then the old columns are dropped.
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. The decisions table
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE attendance_approval (
    id                    UUID          PRIMARY KEY,
    attendance_id         UUID          NOT NULL REFERENCES attendance (id) ON DELETE CASCADE,
    subject               VARCHAR(30)   NOT NULL,
    status                VARCHAR(20)   NOT NULL,
    -- The maker: the admin who entered the day or the units, or who flagged the forgotten check-out. NULL when the
    -- worker's own punch or the system asked for the decision.
    requested_by_admin_id UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    requested_at          TIMESTAMPTZ   NOT NULL,
    -- OVERTIME: the minutes recorded when the decision was asked for, and the minutes approved (never more).
    requested_minutes     INT,
    approved_minutes      INT,
    -- UNITS: the units recorded, and the units approved (never more).
    requested_units       NUMERIC(10, 2),
    approved_units        NUMERIC(10, 2),
    -- MANUAL_ENTRY: the times the admin entered, kept here even after a Reject clears them from the day (AN-2).
    entered_check_in_at   TIMESTAMPTZ,
    entered_check_out_at  TIMESTAMPTZ,
    -- Who decided and when. NULL decided_by on a decided row = the system (SYSTEM_APPROVED, CANCELLED).
    decided_by_admin_id   UUID          REFERENCES admin_user (id) ON DELETE SET NULL,
    decided_at            TIMESTAMPTZ,
    reject_reason         VARCHAR(500),
    superseded_at         TIMESTAMPTZ,
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by            VARCHAR(100)  DEFAULT 'system',
    updated_by            VARCHAR(100),
    version               BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_attendance_approval_subject CHECK (subject IN ('MANUAL_ENTRY', 'FORGOTTEN_CHECKOUT', 'LATE_ARRIVAL',
        'NORMAL_DAY', 'OVERTIME', 'WEEK_OFF_WORK', 'UNITS')),
    CONSTRAINT chk_attendance_approval_status CHECK (status IN ('PENDING', 'APPROVED', 'SELF_APPROVED',
        'SYSTEM_APPROVED', 'REJECTED', 'CANCELLED')),
    -- Decided exactly when no longer PENDING.
    CONSTRAINT chk_attendance_approval_decided_at CHECK ((status = 'PENDING') = (decided_at IS NULL)),
    CONSTRAINT chk_attendance_approval_decided_by CHECK (decided_by_admin_id IS NULL
        OR status IN ('APPROVED', 'SELF_APPROVED', 'REJECTED')),
    -- A rejection always carries its reason (MS §9.3: every rejection is shown with its reason).
    CONSTRAINT chk_attendance_approval_reject_reason CHECK ((status = 'REJECTED') = (reject_reason IS NOT NULL)
        AND (reject_reason IS NULL OR btrim(reject_reason) <> '')),
    -- A forgotten check-out is approved by a person, never rejected and never self-approved (MS §0.4, §7.5).
    CONSTRAINT chk_attendance_approval_forgotten_checkout CHECK (subject <> 'FORGOTTEN_CHECKOUT'
        OR status NOT IN ('REJECTED', 'SELF_APPROVED')),
    -- A pending row is current; a cancelled one was replaced.
    CONSTRAINT chk_attendance_approval_superseded CHECK ((status <> 'PENDING' OR superseded_at IS NULL)
        AND (status <> 'CANCELLED' OR superseded_at IS NOT NULL)),
    CONSTRAINT chk_attendance_approval_minutes CHECK ((subject = 'OVERTIME') = (requested_minutes IS NOT NULL)
        AND (requested_minutes IS NULL OR requested_minutes > 0)
        AND (approved_minutes IS NULL)
            = (subject <> 'OVERTIME' OR status NOT IN ('APPROVED', 'SELF_APPROVED', 'SYSTEM_APPROVED'))
        AND (approved_minutes IS NULL OR approved_minutes BETWEEN 1 AND requested_minutes)),
    CONSTRAINT chk_attendance_approval_units CHECK ((subject = 'UNITS') = (requested_units IS NOT NULL)
        AND (requested_units IS NULL OR requested_units >= 0)
        AND (approved_units IS NULL)
            = (subject <> 'UNITS' OR status NOT IN ('APPROVED', 'SELF_APPROVED', 'SYSTEM_APPROVED'))
        AND (approved_units IS NULL OR approved_units BETWEEN 0 AND requested_units)),
    CONSTRAINT chk_attendance_approval_entered_times CHECK ((subject = 'MANUAL_ENTRY') = (entered_check_in_at IS NOT NULL)
        AND (entered_check_out_at IS NULL OR subject = 'MANUAL_ENTRY')
        AND (entered_check_out_at IS NULL OR entered_check_out_at >= entered_check_in_at))
);

-- At most one current decision per (day, subject): the backstop for two requests racing on the same day.
CREATE UNIQUE INDEX uq_attendance_approval_current ON attendance_approval (attendance_id, subject)
    WHERE superseded_at IS NULL;
-- One day's whole history (the detail view), oldest first.
CREATE INDEX idx_attendance_approval_attendance_id ON attendance_approval (attendance_id, created_at);
-- The approvals queue: by status, oldest request first (pending, or the rejected ones ATW staff follow up).
CREATE INDEX idx_attendance_approval_status_requested_at ON attendance_approval (status, requested_at);

-- ---------------------------------------------------------------------------------------------------------------
-- 2. Copy the decisions held on attendance rows into the new table
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_by_admin_id, requested_at,
                                 requested_minutes, approved_minutes, entered_check_in_at, entered_check_out_at,
                                 decided_by_admin_id, decided_at, created_at, updated_at, created_by, version)
SELECT gen_random_uuid(),
       a.id,
       CASE a.approval_reason
           WHEN 'MANUAL_ENTRY' THEN 'MANUAL_ENTRY'
           WHEN 'FORGOTTEN_CHECKOUT' THEN 'FORGOTTEN_CHECKOUT'
           WHEN 'LATE_ARRIVAL_MANUAL_MODE' THEN 'LATE_ARRIVAL'
           WHEN 'OVERTIME_MANUAL_MODE' THEN 'OVERTIME'
           WHEN 'WEEK_OFF_WORK_MANUAL_MODE' THEN 'WEEK_OFF_WORK'
       END,
       CASE
           WHEN a.approval_status = 'PENDING_APPROVAL' THEN 'PENDING'
           WHEN a.approval_reason = 'FORGOTTEN_CHECKOUT' THEN 'APPROVED'
           ELSE a.approval_status
       END,
       CASE WHEN a.approval_reason = 'MANUAL_ENTRY' THEN a.recorded_by_admin_id END,
       a.created_at,
       CASE WHEN a.approval_reason = 'OVERTIME_MANUAL_MODE' THEN a.overtime_minutes END,
       CASE WHEN a.approval_reason = 'OVERTIME_MANUAL_MODE' AND a.approval_status <> 'PENDING_APPROVAL'
            THEN a.overtime_minutes END,
       CASE WHEN a.approval_reason = 'MANUAL_ENTRY' THEN a.check_in_at END,
       CASE WHEN a.approval_reason = 'MANUAL_ENTRY' THEN a.check_out_at END,
       CASE WHEN a.approval_status <> 'PENDING_APPROVAL' THEN a.approved_by_admin_id END,
       CASE WHEN a.approval_status <> 'PENDING_APPROVAL' THEN COALESCE(a.approved_at, a.updated_at) END,
       now(), now(), 'system', 0
FROM attendance a
WHERE a.approval_status IN ('PENDING_APPROVAL', 'APPROVED', 'SELF_APPROVED')
  AND a.approval_reason IN ('MANUAL_ENTRY', 'FORGOTTEN_CHECKOUT', 'LATE_ARRIVAL_MANUAL_MODE', 'OVERTIME_MANUAL_MODE',
                            'WEEK_OFF_WORK_MANUAL_MODE')
  AND (a.approval_reason <> 'OVERTIME_MANUAL_MODE' OR a.overtime_minutes > 0)
  AND (a.approval_reason <> 'MANUAL_ENTRY' OR a.check_in_at IS NOT NULL);

INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_by_admin_id, requested_at,
                                 requested_units, approved_units, decided_by_admin_id, decided_at,
                                 created_at, updated_at, created_by, version)
SELECT gen_random_uuid(),
       a.id,
       'UNITS',
       CASE a.units_approval_status WHEN 'PENDING_APPROVAL' THEN 'PENDING' ELSE a.units_approval_status END,
       a.units_recorded_by_admin_id,
       a.updated_at,
       a.units_completed,
       CASE WHEN a.units_approval_status <> 'PENDING_APPROVAL' THEN a.units_completed END,
       CASE WHEN a.units_approval_status <> 'PENDING_APPROVAL' THEN a.units_approved_by_admin_id END,
       CASE WHEN a.units_approval_status <> 'PENDING_APPROVAL' THEN COALESCE(a.units_approved_at, a.updated_at) END,
       now(), now(), 'system', 0
FROM attendance a
WHERE a.units_completed IS NOT NULL
  AND a.units_approval_status IN ('PENDING_APPROVAL', 'APPROVED', 'SELF_APPROVED');

-- ---------------------------------------------------------------------------------------------------------------
-- 3. Drop the old approval columns from attendance (their checks first). The units count and its recorder stay:
--    they are facts about the day; their decision is a UNITS row now.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE attendance
    DROP CONSTRAINT chk_attendance_approval_reason_requires_approval,
    DROP CONSTRAINT chk_attendance_approved_pair,
    DROP CONSTRAINT chk_attendance_units_recorded_consistency,
    DROP CONSTRAINT chk_attendance_units_approved_pair,
    DROP COLUMN approval_status,
    DROP COLUMN approval_reason,
    DROP COLUMN approved_by_admin_id,
    DROP COLUMN approved_at,
    DROP COLUMN units_approval_status,
    DROP COLUMN units_approved_by_admin_id,
    DROP COLUMN units_approved_at;

ALTER TABLE attendance
    ADD CONSTRAINT chk_attendance_units_recorded_pair
        CHECK ((units_completed IS NULL) = (units_recorded_by_admin_id IS NULL));

-- The open check-in of an assignment (checked in, not checked out): check-in and check-out look it up on every punch,
-- and step 1h-4's hourly job lists the ones past their cut-off.
CREATE INDEX idx_attendance_open_check_in ON attendance (vacancy_application_id)
    WHERE check_in_at IS NOT NULL AND check_out_at IS NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- 4. Company setting: the normal-day mode (AJ-12, Auto by default); overtime Manual by default (AJ-11). Existing
--    company rows keep the overtime mode they chose.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE attendance_setting
    ADD COLUMN normal_day_approval_mode VARCHAR(10) NOT NULL DEFAULT 'AUTO',
    ADD CONSTRAINT chk_attendance_setting_normal_day_mode CHECK (normal_day_approval_mode IN ('AUTO', 'MANUAL'));

ALTER TABLE attendance_setting ALTER COLUMN overtime_approval_mode SET DEFAULT 'MANUAL';

-- ---------------------------------------------------------------------------------------------------------------
-- 5. The two new Payroll Settings, from 01-Jan-2026 like every other setting.
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO payroll_setting (id, setting_key, value_number, value_text, value_json, effective_from, status, reason,
                             created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'EARLIEST_CHECK_IN_HOURS',         2.0000, NULL, NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §18 AM-12)', now(), now(), 'system', 0),
    (gen_random_uuid(), 'FORGOTTEN_CHECKOUT_CUTOFF_HOURS', 4.0000, NULL, NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §18 AL-10)', now(), now(), 'system', 0);
