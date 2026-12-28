-- =================================================================================================================
-- V85: late-notice arrears (payroll redesign step 2a-3; plan §18 AS-22, AS-29, AT).
--
-- Why
--   A Super Admin can save a statutory change for a date that has already started when a government notice arrives
--   late (a "late notice", V68), e.g. Employee ESIC 0.75% → 1% from 1 April, saved on 20 May. The credits already made
--   for those dates were priced under the old rate, and a saved credit is never worked out again (TRD TR-PAY-01; spec
--   §0.4). Step 2a-3 posts the difference as arrears instead: for each such credit, a CORRECTION credit (the kind V83
--   added) pointing at it, with one statutory line per changed rate worth the credit's base × (new rate − old rate)
--   ÷ 100 (plan Example 9), paid in the first month that isn't released. Only a change of rates gets arrears
--   automatically; a notice that changes anything else that moves money is settled by hand (AS-22).
--
-- What this does
--   1. payroll_correction: the source LATE_NOTICE and statutory_category_version_id, the late notice that caused the
--      arrears. An arrears header names its notice and nothing a person decides (no attendance decision, no maker or
--      checker: the system posts it); an attendance header names its decision and no notice. One arrears header per
--      notice, assignment and day (uq_payroll_correction_late_notice_day): that is how a re-run, or two runs at once,
--      post a day only once, and its index also finds what was posted for a notice.
--   2. payroll_credit_statutory: the line kind ARREARS (the amount a rate change adds on one statutory row; below zero
--      when a rate goes down), always with a base of 0: arrears pay no new wages, so the ECR / ESIC wages and the
--      running totals' bases don't change.
--   3. payroll_late_notice_arrears: one row per late notice payroll has looked at, with where it stands: PENDING
--      (being worked through; a pass with a failed day stays PENDING and the next night runs it again), DONE (every
--      day of the notice was looked at) or NOT_AUTOMATIC (the notice changes more than rates, with the reasons), and
--      when it last ran and what that pass did.
--   4. payroll_anomaly: anomaly_type VARCHAR(20) → VARCHAR(30), so the new kind ARREARS_NOT_AUTOMATIC (21 characters:
--      a credit whose arrears payroll couldn't work out, for staff to settle by hand) fits; a longer limit is a
--      metadata-only change, no row is rewritten. Like every credit-level kind it names its credit
--      (chk_payroll_anomaly_credit_required_for_type) and an admin resolves it. It also names its late notice
--      (statutory_category_version_id, set on that kind only, like V84's period_month), and a notice raises it at most
--      once per credit, resolved or not (uq_payroll_anomaly_late_notice_credit): the nightly pass that looks at a
--      notice's days once more never raises again what staff already settled.
--
-- No data changes: no row can have the new values yet, and every existing row passes the new CHECKs (an attendance
-- header names no notice; every existing statutory line is CALCULATED or CORRECTION; no existing anomaly is
-- ARREARS_NOT_AUTOMATIC or names a notice). Left as they are: V83's
-- chk_payroll_correction_self_approved and chk_payroll_credit_statutory_amounts_non_negative (it binds CALCULATED lines
-- only, so an ARREARS line may be negative), and every payroll_credit CHECK (an arrears credit is a CORRECTION credit).
--
-- Deploy and rollback: only columns, CHECKs, a unique key, a unique index, a table and a longer column limit are
-- added. The
-- previous app version, still serving while the new one starts, never writes a LATE_NOTICE header, an ARREARS line or
-- the new anomaly kind, and doesn't read the new column or table, so nothing it does fails while the revisions switch
-- over. Rolling back to an image from before V85 is safe only until the new version posts its first arrears or raises
-- its first ARREARS_NOT_AUTOMATIC: the old image's enums don't know LATE_NOTICE, ARREARS or that anomaly kind, so
-- whatever loads such a row fails (the corrections list, the credit detail, the pay slip, the anomaly list). After that,
-- roll forward instead, or restore the database from before V85; never delete posted arrears to make a rollback work
-- (they are money history).
--
-- Every statement runs inside Flyway's one transaction (no CREATE INDEX CONCURRENTLY or anything else that can't).
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. payroll_correction: arrears headers
-- ---------------------------------------------------------------------------------------------------------------
-- The late notice (a statutory category version saved with late_notice) whose arrears the header posted. RESTRICT: it
-- is why money moved, so it stays while the header does.
ALTER TABLE payroll_correction
    ADD COLUMN statutory_category_version_id UUID REFERENCES statutory_category_version (id) ON DELETE RESTRICT;

-- V83's list of sources and its shape rule are re-created below (same names), and the shape rule gets a partner.
ALTER TABLE payroll_correction
    DROP CONSTRAINT chk_payroll_correction_source,
    DROP CONSTRAINT chk_payroll_correction_attendance_shape;

ALTER TABLE payroll_correction
    ADD CONSTRAINT chk_payroll_correction_source CHECK (source IN ('ATTENDANCE', 'LATE_NOTICE')),
    -- An attendance correction names the decision that approved it, and no notice.
    ADD CONSTRAINT chk_payroll_correction_attendance_shape
        CHECK (source <> 'ATTENDANCE' OR (attendance_approval_id IS NOT NULL AND statutory_category_version_id IS NULL)),
    -- Arrears name their notice and nothing a person decides: no attendance decision, no maker or checker, never a
    -- self-approval (the system posts them).
    ADD CONSTRAINT chk_payroll_correction_late_notice_shape
        CHECK (source <> 'LATE_NOTICE' OR (statutory_category_version_id IS NOT NULL AND attendance_approval_id IS NULL
               AND requested_by_admin_id IS NULL AND approved_by_admin_id IS NULL AND NOT self_approved)),
    -- One arrears header per notice, assignment and day: a re-run, or two runs at once, post a day only once. NULLs
    -- are distinct, so attendance headers (no notice) are unaffected. Its index (the notice first) also serves "what
    -- was posted for this notice" and the foreign key's check.
    ADD CONSTRAINT uq_payroll_correction_late_notice_day
        UNIQUE (statutory_category_version_id, vacancy_application_id, credit_date);

-- ---------------------------------------------------------------------------------------------------------------
-- 2. payroll_credit_statutory: ARREARS lines
-- ---------------------------------------------------------------------------------------------------------------
-- V83's list with ARREARS appended (same name, re-created).
ALTER TABLE payroll_credit_statutory DROP CONSTRAINT chk_payroll_credit_statutory_line_kind;
ALTER TABLE payroll_credit_statutory
    ADD CONSTRAINT chk_payroll_credit_statutory_line_kind CHECK (line_kind IN ('CALCULATED', 'CORRECTION', 'ARREARS')),
    -- Arrears pay no new wages: the ECR / ESIC wages and the running totals' bases stay as they were (plan §18 AT-3).
    ADD CONSTRAINT chk_payroll_credit_statutory_arrears_base CHECK (line_kind <> 'ARREARS' OR base_amount = 0);

-- ---------------------------------------------------------------------------------------------------------------
-- 3. payroll_late_notice_arrears: where payroll stands with each late notice
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_late_notice_arrears (
    -- The late notice (a statutory category version saved with late_notice); one row each, added the first time
    -- payroll looks at it. RESTRICT: the row is the record of what payroll did for that notice.
    statutory_category_version_id UUID          PRIMARY KEY
        REFERENCES statutory_category_version (id) ON DELETE RESTRICT,
    -- PENDING: being worked through (a pass with a failed day stays PENDING, and the next night runs it again).
    -- DONE: every credit already made for the notice's dates was looked at (arrears posted, or flagged for staff).
    -- NOT_AUTOMATIC: the notice changes more than rates, so payroll works out no arrears for it.
    -- DONE and NOT_AUTOMATIC are never run again.
    status                        VARCHAR(20)   NOT NULL,
    -- Why the notice gets no automatic arrears (what it changes besides rates); set exactly on NOT_AUTOMATIC.
    not_automatic_reason          VARCHAR(1000),
    -- When payroll last ran a pass for the notice, and when it finished with it (DONE or NOT_AUTOMATIC).
    last_run_at                   TIMESTAMPTZ,
    completed_at                  TIMESTAMPTZ,
    -- What the last pass did, e.g. "12 day(s) posted (14 credit(s)), 1 line(s) not automatic, 0 failed."
    last_summary                  VARCHAR(1000),
    created_at                    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at                    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by                    VARCHAR(100)  DEFAULT 'system',
    updated_by                    VARCHAR(100),
    version                       BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_late_notice_arrears_status CHECK (status IN ('PENDING', 'DONE', 'NOT_AUTOMATIC')),
    CONSTRAINT chk_payroll_late_notice_arrears_reason
        CHECK ((status = 'NOT_AUTOMATIC') = (not_automatic_reason IS NOT NULL)),
    CONSTRAINT chk_payroll_late_notice_arrears_reason_not_blank
        CHECK (not_automatic_reason IS NULL OR btrim(not_automatic_reason) <> ''),
    -- A notice that is done says when it finished; one still being worked through hasn't finished.
    CONSTRAINT chk_payroll_late_notice_arrears_completed CHECK (status <> 'DONE' OR completed_at IS NOT NULL),
    CONSTRAINT chk_payroll_late_notice_arrears_pending_not_completed
        CHECK (status <> 'PENDING' OR completed_at IS NULL)
);

-- ---------------------------------------------------------------------------------------------------------------
-- 4. payroll_anomaly: ARREARS_NOT_AUTOMATIC
-- ---------------------------------------------------------------------------------------------------------------
-- Room for its 21 characters. Metadata only: no row is rewritten, and the indexes and CHECKs on the column stay as
-- they are.
ALTER TABLE payroll_anomaly ALTER COLUMN anomaly_type TYPE VARCHAR(30);

-- The late notice an ARREARS_NOT_AUTOMATIC is about, set on that kind only. RESTRICT: it is why the credit was flagged.
ALTER TABLE payroll_anomaly
    ADD COLUMN statutory_category_version_id UUID REFERENCES statutory_category_version (id) ON DELETE RESTRICT;
ALTER TABLE payroll_anomaly
    ADD CONSTRAINT chk_payroll_anomaly_late_notice
        CHECK ((anomaly_type = 'ARREARS_NOT_AUTOMATIC') = (statutory_category_version_id IS NOT NULL));

-- At most one per notice and credit, resolved or not: a notice's later passes (the nightly one that looks at its days
-- once more, or a re-run after a failed day) find it and raise nothing, even once staff settled the credit and
-- resolved it. Its index (the notice first) also serves the foreign key's check.
CREATE UNIQUE INDEX uq_payroll_anomaly_late_notice_credit ON payroll_anomaly (statutory_category_version_id,
                                                                              payroll_credit_id)
    WHERE statutory_category_version_id IS NOT NULL;
