-- V76: fixed per-type vacancy rules replace the admin Field Config (payroll redesign step 1g; plan §18 AJ-1, AJ-2).
--
-- What this does
--   1. Drops vacancy_type_field_config (V45, V51, V73) and the permission vacancy.manage_field_config (V47). Field
--      Config let an admin show or hide five vacancy-form fields per type and pre-fill hidden ones; the backend never
--      enforced it. Now lunch, trial and week-off days are always on the form, the pay fields follow the type's Pay
--      Structure (pay options), and the payout frequency is fixed per type (point 2). Role grants of the permission go
--      with it, because admin_role_permission cascades on delete.
--   2. New read-only table vacancy_type_rule: one row per vacancy type with its payout frequency. Salary is paid
--      monthly; Daily, Hourly and Piece Rate daily. There is no API to change it: a new rule is a new migration.
--      WEEKLY is dropped (the spec also allows weekly for Salary; an approved change, plan §18 AJ-2).
--   3. vacancy.payout_frequency: the server copies it from the rule when a vacancy is saved (a request can no longer
--      set it), and it is locked at publish. Every existing row is reset from the rule (dev data only; a WEEKLY row
--      would no longer load), then the column becomes NOT NULL with a CHECK.

DROP TABLE vacancy_type_field_config;

DELETE FROM admin_permission WHERE code = 'vacancy.manage_field_config';

CREATE TABLE vacancy_type_rule (
    vacancy_type     VARCHAR(20) PRIMARY KEY,
    payout_frequency VARCHAR(20) NOT NULL,
    CONSTRAINT chk_vacancy_type_rule_vacancy_type
        CHECK (vacancy_type IN ('SALARY', 'DAILY', 'HOURLY', 'PIECE_RATE')),
    CONSTRAINT chk_vacancy_type_rule_payout_frequency CHECK (payout_frequency IN ('DAILY', 'MONTHLY'))
);

INSERT INTO vacancy_type_rule (vacancy_type, payout_frequency) VALUES
    ('SALARY',     'MONTHLY'),
    ('DAILY',      'DAILY'),
    ('HOURLY',     'DAILY'),
    ('PIECE_RATE', 'DAILY');

UPDATE vacancy v
SET payout_frequency = r.payout_frequency
FROM vacancy_type_rule r
WHERE r.vacancy_type = v.vacancy_type
  AND v.payout_frequency IS DISTINCT FROM r.payout_frequency;

ALTER TABLE vacancy ALTER COLUMN payout_frequency SET NOT NULL;
ALTER TABLE vacancy ADD CONSTRAINT chk_vacancy_payout_frequency CHECK (payout_frequency IN ('DAILY', 'MONTHLY'));
