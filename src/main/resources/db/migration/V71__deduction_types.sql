-- V71: deduction types become a list in the database (payroll redesign step 1c; plan §4.3, §9.4, §14, D18).
--
-- What this does
--   1. New table deduction_type: name, payslip name, needs approval, display order, Active / Inactive (never
--      deleted). Seeded with today's four enum values in their order: Food, Accommodation, Travel (no approval) and
--      Custom (needs approval; payslip name "Other deduction", as in the mockup).
--   2. worker_deduction.deduction_type_id (FK, NOT NULL, indexed) is filled from the old text column through an
--      explicit mapping. Any value outside the four stops the migration.
--   3. chk_worker_deduction_custom_approval_only (V55) is dropped explicitly: it reads the text column, and
--      PostgreSQL would otherwise drop it silently together with the column. Its rule now lives in the
--      application: a deduction's approval need is fixed when it is created, from its type's "needs approval"
--      (step 1c decision U1), and approving checks only the deduction's own approval_status.
--   4. DESTRUCTIVE (approved in plan §14): the old text column worker_deduction.deduction_type is dropped once the
--      ids are filled.
--   5. New permission payroll.deduction_type_manage. Not granted to any role: super admins pass every check, and a
--      human assigns it on the Roles screen (same precedent as every other new permission).
--
-- Names are unique ignoring capital letters and ALL spaces: the same rule as statutory categories (V68) and Pay
-- Structure components (step 1b decision D1), so "Food", "FOOD" and "F ood" count as one name. The application saves
-- names with whitespace runs collapsed to one ASCII space, so the index's \s and the Java check always agree.

CREATE TABLE deduction_type (
    id             UUID         PRIMARY KEY,
    name           VARCHAR(100) NOT NULL,
    payslip_name   VARCHAR(100) NOT NULL,
    needs_approval BOOLEAN      NOT NULL,
    display_order  INT          NOT NULL,
    status         VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by     VARCHAR(100) DEFAULT 'system',
    updated_by     VARCHAR(100),
    version        BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_deduction_type_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT chk_deduction_type_payslip_name_not_blank CHECK (btrim(payslip_name) <> ''),
    CONSTRAINT chk_deduction_type_display_order_positive CHECK (display_order > 0)
);
CREATE UNIQUE INDEX uq_deduction_type_name_normalized
    ON deduction_type (lower(regexp_replace(name, '\s', '', 'g')));

INSERT INTO deduction_type (id, name, payslip_name, needs_approval, display_order) VALUES
    (gen_random_uuid(), 'Food', 'Food', FALSE, 1),
    (gen_random_uuid(), 'Accommodation', 'Accommodation', FALSE, 2),
    (gen_random_uuid(), 'Travel', 'Travel', FALSE, 3),
    (gen_random_uuid(), 'Custom', 'Other deduction', TRUE, 4);

-- ---------------------------------------------------------------------------------------------- worker_deduction
ALTER TABLE worker_deduction ADD COLUMN deduction_type_id UUID;

UPDATE worker_deduction wd
   SET deduction_type_id = dt.id
  FROM (VALUES ('FOOD', 'Food'), ('ACCOMMODATION', 'Accommodation'), ('TRAVEL', 'Travel'), ('CUSTOM', 'Custom'))
           AS mapping (old_code, type_name)
  JOIN deduction_type dt ON dt.name = mapping.type_name
 WHERE wd.deduction_type = mapping.old_code;

DO $$
DECLARE
    unmapped TEXT;
BEGIN
    SELECT string_agg(DISTINCT deduction_type, ', ') INTO unmapped
      FROM worker_deduction WHERE deduction_type_id IS NULL;
    IF unmapped IS NOT NULL THEN
        RAISE EXCEPTION 'V71: worker_deduction has deduction types outside FOOD, ACCOMMODATION, TRAVEL, CUSTOM: %. '
                        'Map them before running this migration.', unmapped;
    END IF;
END $$;

ALTER TABLE worker_deduction ALTER COLUMN deduction_type_id SET NOT NULL;
ALTER TABLE worker_deduction ADD CONSTRAINT fk_worker_deduction_deduction_type
    FOREIGN KEY (deduction_type_id) REFERENCES deduction_type (id) ON DELETE RESTRICT;
-- The list filter and any "is this type in use" question read it; the table grows without bound.
CREATE INDEX idx_worker_deduction_deduction_type ON worker_deduction (deduction_type_id);

ALTER TABLE worker_deduction DROP CONSTRAINT chk_worker_deduction_custom_approval_only;
ALTER TABLE worker_deduction DROP COLUMN deduction_type;

-- ---------------------------------------------------------------------------------------------- permission
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'payroll.deduction_type_manage', 'payroll', 'deduction_type_manage',
     'Manage deduction types: add, rename, set the payslip name, make Active or Inactive');
