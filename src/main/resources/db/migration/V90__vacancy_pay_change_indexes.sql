-- =================================================================================================================
-- V90: two indexes for the vacancy pay terms changes (payroll redesign step 2e, review follow-up to V89).
--
-- Why
--   1. Cancelling a saved pay terms change deletes its periods (vacancy_pay_structure rows). payroll_credit refers to a
--      period through fk_payroll_credit_pay_terms (V74, ON DELETE RESTRICT), so PostgreSQL checks payroll_credit for
--      every period deleted. No index starts with vacancy_pay_structure_id, so each check reads the whole table: a
--      type move's cancel deletes one period per vacancy, and payroll_credit grows every working day.
--   2. vacancy_pay_change_worker.vacancy_id refers to vacancy (ON DELETE RESTRICT). Its only indexes start with the
--      change or the worker, so the check when a vacancy row is deleted would read the whole table too (V89 indexes
--      every other foreign key's column for the same reason).
--
-- What this does: two indexes. No data or column changes.
--
-- Deploy and rollback: an index changes no result, so the previous app version runs unchanged while the revisions
-- switch over, and rolling back to an image from before V90 leaves the indexes unused but harmless.
--
-- Every statement runs inside Flyway's one transaction (no CREATE INDEX CONCURRENTLY): payroll_credit is small on
-- every environment today, so the short write lock while the index builds is acceptable.
-- =================================================================================================================

-- A period's credits: the foreign key's check when a period is deleted (cancelling a pay terms change).
CREATE INDEX idx_payroll_credit_vacancy_pay_structure ON payroll_credit (vacancy_pay_structure_id);

-- A vacancy's workers to tell, and the foreign key's check when a vacancy row is deleted.
CREATE INDEX idx_vacancy_pay_change_worker_vacancy ON vacancy_pay_change_worker (vacancy_id);
