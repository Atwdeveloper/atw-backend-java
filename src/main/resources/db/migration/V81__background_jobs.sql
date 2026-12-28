-- =================================================================================================================
-- V81: the background jobs (payroll redesign step 1h-4; plan §18 AJ-13, AJ-15, AJ-18, AL-5, AL-7, AJ-20).
--
-- Three independent changes:
--   1. scheduled_job: one row per background job. A job runs on one app copy at a time: a copy claims the row's lease
--      (locked_until) before it runs and gives it back when it is done - the method ShedLock uses, with no new library
--      (AL-5). The row also shows the job's last run, and the last period it finished (an hour, a date or a month), so
--      a second copy whose timer fires a moment later skips a period that is already done.
--   2. event_publication_dead_letter: where the outbox job moves an event whose listener kept failing (after
--      atw.outbox.max-attempts tries, about 16 hours), so it stops being retried and stops holding back newer failures.
--      Nothing reads it: it is for a person to look at and, once the cause is fixed, to move back into
--      event_publication (HANDOVER.md, "Background jobs").
--   3. The BILLING_DAY Payroll Setting (AJ-20: a Payroll Setting, default the 5th; the spec says the 3rd), from
--      01-Jan-2026 like every other setting. The nightly job reads it for the billing-day approvals (AL-7); step 1i
--      will read it for the salary release.
--
-- The two tables are additive: the app version still running during a deploy ignores them. The BILLING_DAY row is NOT
-- harmless to that version: the V80 code loads every live Payroll Settings row and maps its key onto its own list of
-- keys, which has no BILLING_DAY, so its Payroll Settings screens (list, preview, schedule, cancel) answer 500 until the
-- new version takes the traffic. Credits, attendance and every other screen read settings by key and keep working.
-- Rolling the app back to a pre-V81 image therefore needs this row switched off first, and on again when rolling
-- forward (HANDOVER.md, "Background jobs"):
--   UPDATE payroll_setting SET status = 'CANCELLED' WHERE setting_key = 'BILLING_DAY';  -- before rolling back
--   UPDATE payroll_setting SET status = 'ACTIVE'    WHERE setting_key = 'BILLING_DAY';  -- after rolling forward
-- From this version on, the settings screens load only the keys the code knows, so a later migration that adds a key
-- no longer breaks this version.
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. The job lease and last run
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE scheduled_job (
    -- The job, e.g. 'attendance.nightly'. The row is created by the job's first run.
    job_name              VARCHAR(100)  PRIMARY KEY,
    -- The current (or last) holder of the lease: a fresh token per run, and the app copy (host name) that took it.
    lock_token            UUID          NOT NULL,
    locked_by             VARCHAR(255)  NOT NULL,
    locked_at             TIMESTAMPTZ   NOT NULL,
    -- Another copy may take the lease only after this moment. A run sets it to now() when it ends, so a copy that is
    -- killed mid-run holds the lease until it runs out on its own (the job's longest expected run).
    locked_until          TIMESTAMPTZ   NOT NULL,
    -- The last run: when it started and finished, how it went, and its summary line or its error.
    last_started_at       TIMESTAMPTZ   NOT NULL,
    last_finished_at      TIMESTAMPTZ,
    last_outcome          VARCHAR(20)   NOT NULL,
    last_summary          VARCHAR(2000),
    last_error            VARCHAR(2000),
    -- The last period the job finished without an error ('2026-12-25T10' for an hour, '2026-12-25' for a date,
    -- '2026-12' for a month); a run for that same period is skipped. A failed run leaves it as it was, so the next
    -- timer tries that period again.
    last_completed_period VARCHAR(20),
    CONSTRAINT chk_scheduled_job_outcome CHECK (last_outcome IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT chk_scheduled_job_lease CHECK (locked_until >= locked_at)
);

-- ---------------------------------------------------------------------------------------------------------------
-- 2. Events whose listener kept failing (same columns as event_publication, V3)
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE event_publication_dead_letter (
    id                     UUID          PRIMARY KEY,
    listener_id            TEXT          NOT NULL,
    event_type             TEXT          NOT NULL,
    serialized_event       TEXT          NOT NULL,
    publication_date       TIMESTAMPTZ   NOT NULL,
    completion_attempts    INT,
    last_resubmission_date TIMESTAMPTZ,
    -- When the outbox job gave up on it.
    dead_lettered_at       TIMESTAMPTZ   NOT NULL
);

-- ---------------------------------------------------------------------------------------------------------------
-- 3. The new Payroll Setting, from 01-Jan-2026 like every other setting
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO payroll_setting (id, setting_key, value_number, value_text, value_json, effective_from, status, reason,
                             created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'BILLING_DAY', 5.0000, NULL, NULL,
        DATE '2026-01-01', 'ACTIVE', 'Starting value (plan §18 AJ-20)', now(), now(), 'system', 0);
