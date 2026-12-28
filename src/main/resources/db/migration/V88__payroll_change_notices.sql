-- =================================================================================================================
-- V88: payroll change notices (payroll redesign step 2d; owner decisions of 26 Dec 2026, Q1 and Q2).
--
-- Why
--   A statutory change, a Payroll Settings change or a minimum wage change moves what companies pay and what workers
--   get from its date. The owner decided (26 Dec 2026) that each affected company's OWNER is emailed through the
--   existing email outbox when such a change is saved, reminded a few days before it starts, and told when a change
--   they were told about is withdrawn before its date; a late government notice is told after the fact (no reminder:
--   its date has passed). Admins must see who was told and when, so every notice is recorded per company. A failed
--   email never undoes the change: the notice is sent after the change's own transaction has committed.
--
-- What this does
--   1. payroll_change_notice: one row per change and notice kind (CHANGE when the change is saved, REMINDER a few days
--      before it starts, WITHDRAWN when it is cancelled before its date): what it is about (source_kind + source_id: a
--      statutory category version, a payroll_setting row or a minimum_wage_rate row; no foreign key, because the three
--      live in different tables and modules, and a notice is history that outlives its change), the change's date,
--      whether it was a late government notice, its title, and whether it has gone out (PENDING until every affected
--      company was handled, then DONE with how many companies were told and a summary). One per change and kind
--      (uq_payroll_change_notice): a re-run, or two runs at once, add it once.
--   2. payroll_change_notice_recipient: one row per notice and company told: the company's name and the owner email
--      the notice went to (as they were then), how many of the company's vacancies the change touched, and when the
--      email was queued. One per notice and company (uq_payroll_change_notice_recipient): a re-run never emails a
--      company twice. The row and its queued email are written in the same transaction.
--   3. email_template PAYROLL_CHANGE_NOTICE (en): the email. The app writes every text (the subject, the opening line,
--      the change lines, the closing); the template only lays them out, escaped.
--
-- No data changes: two new tables and one new template row.
--
-- Deploy and rollback: the previous app version never reads or writes the new tables or the template, so nothing it
-- does fails while the revisions switch over. Rolling back to an image from before V88 is safe for the data (the old
-- image ignores the tables and the template), but change-notice events still in the outbox can't be delivered by it
-- (it has no listener for them): roll forward to send them.
--
-- Every statement runs inside Flyway's one transaction (no CREATE INDEX CONCURRENTLY or anything else that can't).
-- =================================================================================================================

-- ---------------------------------------------------------------------------------------------------------------
-- 1. payroll_change_notice
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_change_notice (
    id                 UUID          PRIMARY KEY,
    source_kind        VARCHAR(30)   NOT NULL,
    source_id          UUID          NOT NULL,
    notice_kind        VARCHAR(20)   NOT NULL,
    effective_from     DATE          NOT NULL,
    late_notice        BOOLEAN       NOT NULL DEFAULT FALSE,
    title              VARCHAR(200)  NOT NULL,
    status             VARCHAR(20)   NOT NULL,
    companies_notified INTEGER       NOT NULL DEFAULT 0,
    last_summary       VARCHAR(500),
    completed_at       TIMESTAMPTZ,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by         VARCHAR(100)  DEFAULT 'system',
    updated_by         VARCHAR(100),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_change_notice_source_kind
        CHECK (source_kind IN ('STATUTORY_VERSION', 'PAYROLL_SETTING', 'MINIMUM_WAGE_RATE')),
    CONSTRAINT chk_payroll_change_notice_notice_kind CHECK (notice_kind IN ('CHANGE', 'REMINDER', 'WITHDRAWN')),
    CONSTRAINT chk_payroll_change_notice_status CHECK (status IN ('PENDING', 'DONE')),
    CONSTRAINT chk_payroll_change_notice_companies_notified CHECK (companies_notified >= 0),
    CONSTRAINT chk_payroll_change_notice_title_not_blank CHECK (btrim(title) <> ''),
    -- One notice of each kind per change: a re-run, or two runs at once, add it once. Its index (source first) also
    -- finds a change's other notices (the reminder looks for a withdrawal or an earlier reminder).
    CONSTRAINT uq_payroll_change_notice UNIQUE (source_kind, source_id, notice_kind),
    -- A notice that has gone out says when; one still going out hasn't.
    CONSTRAINT chk_payroll_change_notice_done CHECK ((status = 'DONE') = (completed_at IS NOT NULL)),
    -- A late government notice's date has already started when it is saved, so it never gets a reminder.
    CONSTRAINT chk_payroll_change_notice_reminder_not_late CHECK (notice_kind <> 'REMINDER' OR NOT late_notice)
);

-- The admin list, newest first.
CREATE INDEX idx_payroll_change_notice_created ON payroll_change_notice (created_at DESC);
-- The daily reminder job: the change notices of changes not saved late, by the date the change starts.
CREATE INDEX idx_payroll_change_notice_due ON payroll_change_notice (effective_from)
    WHERE notice_kind = 'CHANGE' AND NOT late_notice;

COMMENT ON TABLE payroll_change_notice IS
    'One email notice about a payroll change (statutory, Payroll Settings or minimum wage) to the owners of the '
    'companies whose vacancies it affects: CHANGE when the change is saved, REMINDER a few days before it starts, '
    'WITHDRAWN when it is cancelled before its date (payroll redesign step 2d). Who was told is in '
    'payroll_change_notice_recipient.';
COMMENT ON COLUMN payroll_change_notice.source_kind IS
    'What kind of change the notice is about: STATUTORY_VERSION (a statutory_category_version), PAYROLL_SETTING (a '
    'payroll_setting row) or MINIMUM_WAGE_RATE (a minimum_wage_rate row).';
COMMENT ON COLUMN payroll_change_notice.source_id IS
    'The id of the changed row, in the table source_kind names. No foreign key: the three tables belong to different '
    'modules, and the notice is kept as history.';
COMMENT ON COLUMN payroll_change_notice.notice_kind IS
    'CHANGE (sent when the change was saved), REMINDER (sent a few days before it starts) or WITHDRAWN (sent when a '
    'change the companies were told about was cancelled before its date).';
COMMENT ON COLUMN payroll_change_notice.effective_from IS 'The date the change starts (or was due to start).';
COMMENT ON COLUMN payroll_change_notice.late_notice IS
    'Whether the change was saved as a late government notice, for a date that had already started: told after the '
    'fact, never reminded.';
COMMENT ON COLUMN payroll_change_notice.title IS
    'What the change is, in a few words, e.g. "Statutory change: ESIC"; the emails start their subject with it.';
COMMENT ON COLUMN payroll_change_notice.status IS
    'PENDING while the notice is going out (a failed run stays PENDING and is retried), DONE once every affected '
    'company was handled.';
COMMENT ON COLUMN payroll_change_notice.companies_notified IS 'How many companies were emailed (its recipient rows).';
COMMENT ON COLUMN payroll_change_notice.last_summary IS
    'What the last run did, in plain words, e.g. "Queued 4 emails; 1 affected company has no active owner to email."';
COMMENT ON COLUMN payroll_change_notice.completed_at IS 'When the notice went out (set exactly when DONE).';

-- ---------------------------------------------------------------------------------------------------------------
-- 2. payroll_change_notice_recipient
-- ---------------------------------------------------------------------------------------------------------------
CREATE TABLE payroll_change_notice_recipient (
    id             UUID          PRIMARY KEY,
    -- RESTRICT: the recipients are the record of the notice.
    notice_id      UUID          NOT NULL REFERENCES payroll_change_notice (id) ON DELETE RESTRICT,
    -- RESTRICT: a company that was told is kept (companies are soft-deleted).
    company_id     UUID          NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    company_name   VARCHAR(255)  NOT NULL,
    email          VARCHAR(320)  NOT NULL,
    vacancy_count  INTEGER       NOT NULL,
    queued_at      TIMESTAMPTZ   NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by     VARCHAR(100)  DEFAULT 'system',
    updated_by     VARCHAR(100),
    version        BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_payroll_change_notice_recipient_vacancy_count CHECK (vacancy_count >= 0),
    -- One email per notice and company: a re-run never emails a company twice. Its index (the notice first) also
    -- serves the notice's recipient list and the foreign key's check.
    CONSTRAINT uq_payroll_change_notice_recipient UNIQUE (notice_id, company_id)
);

-- A company's notices, and the foreign key's check when a company row is deleted.
CREATE INDEX idx_payroll_change_notice_recipient_company ON payroll_change_notice_recipient (company_id);

COMMENT ON TABLE payroll_change_notice_recipient IS
    'One company told by one payroll change notice: the owner email it went to and when it was queued in the email '
    'outbox (payroll redesign step 2d).';
COMMENT ON COLUMN payroll_change_notice_recipient.notice_id IS 'The notice (payroll_change_notice).';
COMMENT ON COLUMN payroll_change_notice_recipient.company_id IS 'The company told.';
COMMENT ON COLUMN payroll_change_notice_recipient.company_name IS 'The company''s name when it was told.';
COMMENT ON COLUMN payroll_change_notice_recipient.email IS
    'The company owner''s email the notice went to, as it was then.';
COMMENT ON COLUMN payroll_change_notice_recipient.vacancy_count IS
    'How many of the company''s running vacancies the change touched when the notice went out (0 for a withdrawal '
    'copied from a notice that had none).';
COMMENT ON COLUMN payroll_change_notice_recipient.queued_at IS
    'When the email was queued in the outbox (written in the same transaction as this row).';

-- ---------------------------------------------------------------------------------------------------------------
-- 3. The email (same columns as COMPANY_OWNER_INVITE, V37). The subject is a Thymeleaf TEXT template, the body an
--    HTML one: every value is printed with th:text (escaped), lists with th:each, the optional parts with th:if.
--    Variables, all written by the app: subject, ownerName (may be empty), companyName, intro, changes (a list),
--    reason (may be empty), vacancies (a list of at most 20 codes), moreVacancies (e.g. "and 3 more", may be empty),
--    closing.
-- ---------------------------------------------------------------------------------------------------------------
INSERT INTO email_template (id, code, subject, body_html, locale, active, description, created_at, updated_at,
                            created_by, version)
VALUES (
    gen_random_uuid(),
    'PAYROLL_CHANGE_NOTICE',
    '[(${subject})]',
    '<p th:if="${ownerName != null}">Hi <span th:text="${ownerName}">there</span>,</p>
<p th:if="${ownerName == null}">Hello,</p>
<p th:text="${intro}">What changes, and from when.</p>
<ul>
<li th:each="change : ${changes}" th:text="${change}">A change.</li>
</ul>
<p th:if="${reason != null}">Reason: <span th:text="${reason}">The reason.</span></p>
<p th:if="${!#lists.isEmpty(vacancies)}">The vacancies of <span th:text="${companyName}">your company</span> it applies to: <span th:each="code, it : ${vacancies}"><span th:text="${code}">VAC</span><span th:if="${!it.last}">, </span></span><span th:if="${moreVacancies != null}"> <span th:text="${moreVacancies}">and more</span></span>.</p>
<p th:text="${closing}">The closing.</p>',
    'en', TRUE, 'A payroll change (statutory, Payroll Settings or minimum wage) that affects a company''s vacancies: '
        || 'emailed to the company owner when saved, as a reminder before it starts, and when withdrawn',
    now(), now(), 'system', 0
);
