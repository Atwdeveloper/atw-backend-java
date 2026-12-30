-- Payroll redesign step 2h (plan §4.7, §18 BB): Cancellation Compensation. An admin cancels or shortens a published
-- vacancy for the company (there is no company portal yet); each confirm is one row here, with one share per worker
-- charged. Compensation, not wages: no statutory, no deductions, never on a pay slip. The company is billed it on its
-- own invoice line; workers are paid only after the company pays (the payout waits for billing and the wallet).

CREATE TABLE cancellation_compensation (
    id                      UUID           PRIMARY KEY,
    -- The admin screen's key for one confirm: a repeated confirm (a double click, a retry) finds this row.
    request_id              UUID           NOT NULL,
    -- RESTRICT: published vacancies and companies are never deleted.
    vacancy_id              UUID           NOT NULL REFERENCES vacancy (id) ON DELETE RESTRICT,
    company_id              UUID           NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    vacancy_code            VARCHAR(30)    NOT NULL,
    vacancy_type            VARCHAR(20)    NOT NULL,
    action                  VARCHAR(10)    NOT NULL,
    -- The vacancy's end date before, and its last kept day after (NULL: a cancel that keeps no day).
    old_end_date            DATE           NOT NULL,
    last_kept_day           DATE,
    -- The first removed working day (week-offs skipped) and its shift start; NULL when no working day was removed.
    first_removed_day       DATE,
    shift_starts_at         TIMESTAMPTZ,
    hours_before            NUMERIC(10, 2),
    window_percent          NUMERIC(7, 4)  NOT NULL,
    pay_rate                NUMERIC(10, 2) NOT NULL,
    one_day_wage            NUMERIC(14, 6) NOT NULL,
    -- Workers booked on the first removed day, and those left out because they were on approved leave that day.
    workers_booked          INT            NOT NULL,
    workers_on_leave        INT            NOT NULL,
    total_amount            NUMERIC(14, 2) NOT NULL,
    status                  VARCHAR(20)    NOT NULL,
    -- Who at the company asked, when and how, as the admin typed it.
    requested_by            VARCHAR(500)   NOT NULL,
    -- SET NULL: the record outlives the admin's account.
    confirmed_by_admin_id   UUID           REFERENCES admin_user (id) ON DELETE SET NULL,
    confirmed_at            TIMESTAMPTZ    NOT NULL,
    -- The settings the charge was worked out with (the windows, the Piece Rate one-day wage, the earliest check-in).
    settings_snapshot       JSONB          NOT NULL,
    void_reason             VARCHAR(500),
    voided_by_admin_id      UUID           REFERENCES admin_user (id) ON DELETE SET NULL,
    voided_at               TIMESTAMPTZ,
    created_at              TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by              VARCHAR(100)   DEFAULT 'system',
    updated_by              VARCHAR(100),
    version                 BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_cancellation_compensation_request UNIQUE (request_id),
    CONSTRAINT chk_cancellation_compensation_action CHECK (action IN ('CANCEL', 'SHORTEN')),
    CONSTRAINT chk_cancellation_compensation_type CHECK (vacancy_type IN ('DAILY', 'HOURLY', 'SALARY', 'PIECE_RATE')),
    CONSTRAINT chk_cancellation_compensation_status
        CHECK (status IN ('AWAITING_PAYMENT', 'NO_CHARGE', 'VOIDED')),
    -- A shorten always keeps a day; only a cancel before the vacancy's first day keeps none.
    CONSTRAINT chk_cancellation_compensation_kept CHECK (action = 'CANCEL' OR last_kept_day IS NOT NULL),
    CONSTRAINT chk_cancellation_compensation_kept_before_end
        CHECK (last_kept_day IS NULL OR last_kept_day < old_end_date),
    CONSTRAINT chk_cancellation_compensation_removed
        CHECK ((first_removed_day IS NULL) = (shift_starts_at IS NULL)
            AND (first_removed_day IS NULL) = (hours_before IS NULL)),
    CONSTRAINT chk_cancellation_compensation_removed_after_kept
        CHECK (first_removed_day IS NULL OR last_kept_day IS NULL OR first_removed_day > last_kept_day),
    CONSTRAINT chk_cancellation_compensation_percent CHECK (window_percent BETWEEN 0 AND 100),
    CONSTRAINT chk_cancellation_compensation_amounts
        CHECK (pay_rate >= 0 AND one_day_wage >= 0 AND total_amount >= 0),
    CONSTRAINT chk_cancellation_compensation_counts CHECK (workers_booked >= 0 AND workers_on_leave >= 0),
    -- Nothing to pay is NO_CHARGE; something to pay waits for the company (or was voided by a Super Admin).
    CONSTRAINT chk_cancellation_compensation_no_charge CHECK (status <> 'NO_CHARGE' OR total_amount = 0),
    CONSTRAINT chk_cancellation_compensation_awaiting CHECK (status = 'NO_CHARGE' OR total_amount > 0),
    CONSTRAINT chk_cancellation_compensation_requested_by CHECK (btrim(requested_by) <> ''),
    CONSTRAINT chk_cancellation_compensation_void
        CHECK ((status = 'VOIDED') = (voided_at IS NOT NULL)
            AND (status = 'VOIDED') = (void_reason IS NOT NULL))
);

COMMENT ON TABLE cancellation_compensation IS
    'One confirmed cancel or shorten of a published vacancy (payroll redesign step 2h, plan §4.7, §18 BB): what the '
    'company owes its booked workers, fixed at confirm. Compensation, not wages. A Super Admin may void it until it '
    'is invoiced; the vacancy change itself is never undone.';
COMMENT ON COLUMN cancellation_compensation.window_percent IS
    'The window''s % for the hours left before the first removed day''s shift start (Payroll Settings, Cancellation '
    'windows, as at confirm).';
COMMENT ON COLUMN cancellation_compensation.one_day_wage IS
    'One booked worker''s one-day wage: Daily = the day rate; Hourly = the rate x the shift''s paid hours; Salary = '
    'the salary / the days in the removed day''s month; Piece Rate = the setting.';

CREATE INDEX idx_cancellation_compensation_company ON cancellation_compensation (company_id, confirmed_at DESC);
CREATE INDEX idx_cancellation_compensation_vacancy ON cancellation_compensation (vacancy_id, confirmed_at);
CREATE INDEX idx_cancellation_compensation_awaiting ON cancellation_compensation (company_id)
    WHERE status = 'AWAITING_PAYMENT';

CREATE TABLE cancellation_compensation_share (
    id                            UUID           PRIMARY KEY,
    cancellation_compensation_id  UUID           NOT NULL
        REFERENCES cancellation_compensation (id) ON DELETE RESTRICT,
    vacancy_application_id        UUID           NOT NULL REFERENCES vacancy_application (id) ON DELETE RESTRICT,
    worker_id                     UUID           NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    amount                        NUMERIC(14, 2) NOT NULL,
    created_at                    TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at                    TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by                    VARCHAR(100)   DEFAULT 'system',
    updated_by                    VARCHAR(100),
    version                       BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_cancellation_compensation_share UNIQUE (cancellation_compensation_id, vacancy_application_id),
    -- A worker with nothing to get has no share (a 0% window charges nobody).
    CONSTRAINT chk_cancellation_compensation_share_amount CHECK (amount > 0)
);

COMMENT ON TABLE cancellation_compensation_share IS
    'One booked worker''s share of a Cancellation Compensation (step 2h): the one-day wage x the window''s %, to the '
    'paisa (half-up). Paid to the worker only after the company pays; never shown to the worker before that.';

CREATE INDEX idx_cancellation_compensation_share_application
    ON cancellation_compensation_share (vacancy_application_id);
CREATE INDEX idx_cancellation_compensation_share_worker ON cancellation_compensation_share (worker_id);

-- BB-7 and BB-9: a leave day removed by a cancel or shorten gives its Earned Leave back and is marked here, so the day
-- draws it again if an extension brings it back (like el_withheld_for_festival for a festival, V97).
ALTER TABLE leave_application
    ADD COLUMN el_returned_for_removed_day BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_leave_application_el_returned_not_applied
        CHECK (NOT (el_applied AND el_returned_for_removed_day));
COMMENT ON COLUMN leave_application.el_returned_for_removed_day IS
    'The day was removed from the vacancy by a cancel or shorten (step 2h) and its Earned Leave went back; it draws EL '
    'again if an end-date extension brings the day back. Never true together with el_applied.';
