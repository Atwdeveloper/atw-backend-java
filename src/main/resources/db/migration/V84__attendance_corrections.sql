-- =================================================================================================================
-- V84: attendance correction requests, the change summary and the month-net anomaly (payroll redesign step 2a-2;
-- plan §18 AS-43 to AS-66).
--
-- Why
--   Step 2a-1 (V83) built the engine that posts a correction of a credited day. Step 2a-2 lets an admin ask for one
--   from attendance: a CORRECTION decision on the day that carries the corrected facts, the facts they replace and the
--   amounts the maker reviewed. A second admin approves it (or the maker self-approves within AS-55's limits) in the
--   one transaction that also posts the payroll correction. Payroll keeps a short text of what changed on its
--   correction header (AS-61), and a worker's payroll month whose payable net is below zero is flagged until it is
--   back at zero or more (AS-62).
--
-- What this does
--   1. attendance_approval: the subject CORRECTION and its columns (AS-45, AS-56, AS-59):
--      - request_reason: why the maker asks for the correction;
--      - the corrected facts: check-in and check-out, units, overtime minutes, or marks_absent;
--      - the day's facts when the correction was asked for (prior_*: status, times, units, paid overtime minutes),
--        kept for the audit;
--      - the preview the maker reviewed: its fingerprint and its gross and net change, so the queue shows the amounts
--        without running the payroll engine for each row.
--      CHECKs keep these columns empty (marks_absent FALSE) on every other subject; require the reason, the prior
--      status and the preview on a CORRECTION; say a correction either marks the day absent (no times, units or
--      minutes) or gives both times, the check-out after the check-in; keep every number at zero or more; and never
--      let the system approve a correction (AS-57: billing day never approves one).
--   2. payroll_correction.change_summary: the text of what changed that attendance writes (AS-61), e.g.
--      "Check-out 17:00 → 18:00; overtime 0 → 60 min". The pay slip and the corrections list show it.
--   3. payroll_anomaly (AS-62): period_month, the payroll month a MONTH_NET_NEGATIVE is about (the 1st of the month,
--      set on that type only); at most one open MONTH_NET_NEGATIVE per worker and month (a partial unique index, the
--      key of the raise's ON CONFLICT); and, as it resolves by itself, a resolved MONTH_NET_NEGATIVE names no admin
--      (the resolution CHECK is relaxed for that type only). RELEASE_SHORTFALL (AS-63) needs no change: like every
--      credit-level kind it names its credit.
--   4. payroll_credit: a partial index for the corrections list (one company's corrections of a payroll month).
--   5. payroll_credit: an index on updated_at, so the nightly month-net step finds the credits created or changed
--      since it last ran without reading the whole table (a trial's release changes a month's net without creating
--      a credit, so the step looks at updated_at, which every insert and update stamps).
--
-- Left as they are: attendance_approval's minutes, units and entered-times CHECKs and uq_attendance_approval_current
-- (a CORRECTION keeps requested_*, approved_* and entered_* NULL, and is one current decision per day and subject like
-- any other); chk_payroll_anomaly_credit_required_for_type (both new kinds name a credit);
-- uq_payroll_anomaly_open_worker_level and its ON CONFLICT (it covers rows without a credit, so it never sees a
-- MONTH_NET_NEGATIVE); idx_payroll_anomaly_worker_type_unresolved. The month-net sum reads one worker's payroll month,
-- which V79's idx_payroll_credit_worker_payroll_month (worker_id, payroll_month, credit_date) already serves, so it
-- gets no index of its own. No data changes: on every existing row the new columns are NULL (marks_absent FALSE),
-- which every new CHECK accepts, and no MONTH_NET_NEGATIVE row exists yet.
--
-- Deploy and rollback (AS-66): only columns, CHECKs, indexes and one relaxed CHECK are added. The previous app
-- version, still serving while the new one starts, never writes a CORRECTION decision, a change summary or a period
-- month, and doesn't read them. The rows it writes leave the new columns NULL (marks_absent FALSE), which the CHECKs
-- accept, and it resolves the anomalies it knows with an admin, which the relaxed CHECK still asks for. So nothing it
-- does fails while the revisions switch over (no correction can exist before the new version serves requests).
-- Rolling back to an image from before V84 is safe only until the new version writes its first CORRECTION decision
-- or its first MONTH_NET_NEGATIVE or RELEASE_SHORTFALL anomaly: the old image's enums don't know those values, so
-- whatever loads such a row fails (the approvals queue and its counts, the attendance report, the payroll walk that
-- reads a day's decisions, the anomaly list). After that, roll forward instead, or restore the database from before
-- V84; never delete those rows to make a rollback work (an approved correction is the record of why money moved).
-- HANDOVER.md, "Deploying V84 and rolling back past it", has the checks.
--
-- Every statement runs inside Flyway's one transaction (no CREATE INDEX CONCURRENTLY or anything else that can't).
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. attendance_approval: the CORRECTION subject and its columns
-- ---------------------------------------------------------------------------------------------------------------
-- V78's list with CORRECTION appended (same name, re-created).
ALTER TABLE attendance_approval DROP CONSTRAINT chk_attendance_approval_subject;
ALTER TABLE attendance_approval
    ADD CONSTRAINT chk_attendance_approval_subject CHECK (subject IN ('MANUAL_ENTRY', 'FORGOTTEN_CHECKOUT',
        'LATE_ARRIVAL', 'NORMAL_DAY', 'OVERTIME', 'WEEK_OFF_WORK', 'UNITS', 'CORRECTION'));

ALTER TABLE attendance_approval
    -- Why the maker asks for the correction (AS-59: also the reason on each adjustment row the approval writes).
    ADD COLUMN request_reason             VARCHAR(500),
    -- The corrected facts (AS-45): a worked day's two times, its units (Piece Rate) and its overtime minutes (Manual
    -- overtime mode); or marks_absent, with none of them.
    ADD COLUMN corrected_check_in_at      TIMESTAMPTZ,
    ADD COLUMN corrected_check_out_at     TIMESTAMPTZ,
    ADD COLUMN corrected_units            NUMERIC(10, 2),
    ADD COLUMN corrected_overtime_minutes INTEGER,
    ADD COLUMN marks_absent               BOOLEAN        NOT NULL DEFAULT FALSE,
    -- The day's facts when the correction was asked for (AS-59): status, times, units and paid overtime minutes.
    ADD COLUMN prior_status               VARCHAR(30),
    ADD COLUMN prior_check_in_at          TIMESTAMPTZ,
    ADD COLUMN prior_check_out_at         TIMESTAMPTZ,
    ADD COLUMN prior_units                NUMERIC(10, 2),
    ADD COLUMN prior_overtime_minutes     INTEGER,
    -- The preview the maker reviewed (AS-56): its fingerprint (a SHA-256 as 64 lower-case hex digits, as
    -- payroll_correction keeps it) and its gross and net change, at the scale payroll stores money.
    ADD COLUMN preview_fingerprint        VARCHAR(64),
    ADD COLUMN preview_gross_change       NUMERIC(14, 6),
    ADD COLUMN preview_net_change         NUMERIC(14, 6);

ALTER TABLE attendance_approval
    -- The correction columns belong to a CORRECTION: every other subject leaves them empty.
    ADD CONSTRAINT chk_attendance_approval_correction_columns CHECK (subject = 'CORRECTION'
        OR (request_reason IS NULL AND corrected_check_in_at IS NULL AND corrected_check_out_at IS NULL
            AND corrected_units IS NULL AND corrected_overtime_minutes IS NULL AND marks_absent = FALSE
            AND prior_status IS NULL AND prior_check_in_at IS NULL AND prior_check_out_at IS NULL
            AND prior_units IS NULL AND prior_overtime_minutes IS NULL AND preview_fingerprint IS NULL
            AND preview_gross_change IS NULL AND preview_net_change IS NULL)),
    -- A correction always says why, what the day was, and what the maker reviewed.
    ADD CONSTRAINT chk_attendance_approval_correction_required CHECK (subject <> 'CORRECTION'
        OR (request_reason IS NOT NULL AND btrim(request_reason) <> '' AND prior_status IS NOT NULL
            AND preview_fingerprint IS NOT NULL AND preview_fingerprint ~ '^[0-9a-f]{64}$'
            AND preview_gross_change IS NOT NULL AND preview_net_change IS NOT NULL)),
    -- Absent (no times, units or minutes), or worked: both times, the check-out after the check-in.
    ADD CONSTRAINT chk_attendance_approval_correction_facts CHECK (subject <> 'CORRECTION'
        OR (marks_absent AND corrected_check_in_at IS NULL AND corrected_check_out_at IS NULL
            AND corrected_units IS NULL AND corrected_overtime_minutes IS NULL)
        OR (NOT marks_absent AND corrected_check_in_at IS NOT NULL AND corrected_check_out_at IS NOT NULL
            AND corrected_check_out_at > corrected_check_in_at)),
    ADD CONSTRAINT chk_attendance_approval_correction_numbers CHECK (
        (corrected_units IS NULL OR corrected_units >= 0)
        AND (corrected_overtime_minutes IS NULL OR corrected_overtime_minutes >= 0)
        AND (prior_units IS NULL OR prior_units >= 0)
        AND (prior_overtime_minutes IS NULL OR prior_overtime_minutes >= 0)),
    -- Billing day never approves a correction (AS-57): a person approves it, against the amounts they reviewed.
    ADD CONSTRAINT chk_attendance_approval_correction_not_system CHECK (subject <> 'CORRECTION'
        OR status <> 'SYSTEM_APPROVED');

-- ---------------------------------------------------------------------------------------------------------------
-- 2. The change summary on the correction header (AS-61). NULL on the headers step 2a-1 posted.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_correction ADD COLUMN change_summary VARCHAR(500);

-- ---------------------------------------------------------------------------------------------------------------
-- 3. payroll_anomaly: MONTH_NET_NEGATIVE names its month, is open once per worker and month, and resolves by itself
--    (AS-62)
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_anomaly ADD COLUMN period_month DATE;
-- Set exactly on a MONTH_NET_NEGATIVE, and always the 1st of a month (the cast to timestamp keeps date_trunc
-- immutable, as in V79's payroll month CHECK).
ALTER TABLE payroll_anomaly
    ADD CONSTRAINT chk_payroll_anomaly_period_month CHECK (
        (anomaly_type = 'MONTH_NET_NEGATIVE') = (period_month IS NOT NULL)
        AND (period_month IS NULL OR period_month = date_trunc('month', period_month::timestamp)::date));

-- A resolved anomaly names the admin who resolved it, except a MONTH_NET_NEGATIVE, which resolves by itself once the
-- month's net is back at zero or more (same name, re-created).
ALTER TABLE payroll_anomaly DROP CONSTRAINT chk_payroll_anomaly_resolution_consistency;
ALTER TABLE payroll_anomaly
    ADD CONSTRAINT chk_payroll_anomaly_resolution_consistency CHECK (
        (resolved = FALSE AND resolved_at IS NULL AND resolved_by_admin_id IS NULL)
        OR (resolved = TRUE AND resolved_at IS NOT NULL
            AND (resolved_by_admin_id IS NOT NULL OR anomaly_type = 'MONTH_NET_NEGATIVE')));

-- One open MONTH_NET_NEGATIVE per worker and payroll month, across companies (TR-PAY-30): the key the raise's
-- ON CONFLICT names, so two postings at once can't both add it. The nightly step reads the open ones through it too.
CREATE UNIQUE INDEX uq_payroll_anomaly_open_month_net ON payroll_anomaly (worker_id, period_month)
    WHERE resolved = FALSE AND anomaly_type = 'MONTH_NET_NEGATIVE';

-- ---------------------------------------------------------------------------------------------------------------
-- 4. The corrections list: one company's CORRECTION credits of a payroll month (partial: corrections are few).
-- ---------------------------------------------------------------------------------------------------------------
CREATE INDEX idx_payroll_credit_correction_company_month ON payroll_credit (company_id, payroll_month)
    WHERE credit_type = 'CORRECTION';

-- ---------------------------------------------------------------------------------------------------------------
-- 5. The nightly month-net step (AS-62): the credits created or changed since its start time. A btree, not BRIN:
--    releases update rows, so their physical order drifts from updated_at.
-- ---------------------------------------------------------------------------------------------------------------
CREATE INDEX idx_payroll_credit_updated_at ON payroll_credit (updated_at);
