-- 2 Jan 2027 hardening (plan §18 BC): a vacancy that ran to its end date becomes EXPIRED. The nightly job marks it once
-- the end date has passed and the last shift's check-out has closed, and ends its bookings (VACANCY_ENDED). The unused
-- status COMPLETED (never written by any code) is renamed EXPIRED, and the status column gets the check it never had.

-- Nothing was ever saved as COMPLETED; these only make sure no old value is left for the check below.
UPDATE vacancy SET status = 'EXPIRED' WHERE status = 'COMPLETED';
UPDATE vacancy_status_history SET to_status = 'EXPIRED' WHERE to_status = 'COMPLETED';
UPDATE vacancy_status_history SET from_status = 'EXPIRED' WHERE from_status = 'COMPLETED';

ALTER TABLE vacancy
    ADD CONSTRAINT chk_vacancy_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'CANCELLED', 'EXPIRED'));

COMMENT ON COLUMN vacancy.status IS
    'DRAFT -> PUBLISHED -> CANCELLED (an admin cancelled it for the company, step 2h) or EXPIRED (it ran to its end date: '
    'set by the nightly job once the last shift''s check-out has closed, plan §18 BC-5). Neither end state is ever '
    'edited or reopened.';

-- The nightly expiry's list (VacancyRepository#findIdsToExpire): published vacancies whose end date has passed. The
-- partial index stays small: a vacancy leaves it when it expires or is cancelled.
CREATE INDEX idx_vacancy_published_end_date ON vacancy (end_date) WHERE status = 'PUBLISHED';
