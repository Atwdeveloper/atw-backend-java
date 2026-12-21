-- V72: designation statutory switches move to payroll and follow the date (payroll redesign step 1c; plan §4.2
-- condition 3, §7, §9.4, §14, §18 K).
--
-- What this does
--   1. New table designation_statutory_setting: one statutory category switched On or Off for one designation from a
--      date, with a reason. Owned by payroll, so masterdata never depends on payroll (that would be a module loop,
--      §18 K). "No row = On": a designation follows every category unless a row in force on the date says Off, so a
--      new designation or a new category needs no rows.
--   2. Copies today's OFF switches (designation.pf_enabled / esic_enabled / gratuity_enabled = false) as rows from
--      01-Jan-2026, the date every Statutory screen version starts (V68). PF → EPF (today's switch gates employee and
--      employer PF, the whole category), ESIC → ESIC, Gratuity → GRATUITY. An ON switch needs no row.
--   3. DESTRUCTIVE (approved in plan §14): drops the three boolean columns once copied. max_daily_gross_pay_cap
--      stays on designation (masterdata); only its endpoint changes.
--
-- A changed switch is a new row from a future date (Super Admin + reason); a scheduled row can be cancelled before
-- its date (status CANCELLED, kept for the audit trail), like Payroll Settings. Deleting a designation (a hard delete
-- in masterdata) deletes its switches: they are its configuration, and masterdata can't know this table exists.

CREATE TABLE designation_statutory_setting (
    id                    UUID         PRIMARY KEY,
    designation_id        UUID         NOT NULL REFERENCES designation (id) ON DELETE CASCADE,
    statutory_category_id UUID         NOT NULL REFERENCES statutory_category (id) ON DELETE RESTRICT,
    enabled               BOOLEAN      NOT NULL,
    effective_from        DATE         NOT NULL,
    reason                VARCHAR(500) NOT NULL,
    status                VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by            VARCHAR(100) DEFAULT 'system',
    updated_by            VARCHAR(100),
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_designation_statutory_setting_status CHECK (status IN ('ACTIVE', 'CANCELLED')),
    CONSTRAINT chk_designation_statutory_setting_reason_not_blank CHECK (btrim(reason) <> '')
);
-- One live switch per designation, category and date. It also serves "the switches of one designation on a date"
-- (designation_id leads), the only read path.
CREATE UNIQUE INDEX uq_designation_statutory_setting_live
    ON designation_statutory_setting (designation_id, statutory_category_id, effective_from)
    WHERE status = 'ACTIVE';
CREATE INDEX idx_designation_statutory_setting_category ON designation_statutory_setting (statutory_category_id);

-- ---------------------------------------------------------------------------------------------- copy the OFF switches
DO $$
DECLARE
    epf      UUID;
    esic     UUID;
    gratuity UUID;
BEGIN
    SELECT id INTO epf FROM statutory_category WHERE code = 'EPF';
    SELECT id INTO esic FROM statutory_category WHERE code = 'ESIC';
    SELECT id INTO gratuity FROM statutory_category WHERE code = 'GRATUITY';
    IF epf IS NULL OR esic IS NULL OR gratuity IS NULL THEN
        RAISE EXCEPTION 'V72: the statutory categories EPF, ESIC and GRATUITY (V68) must exist before the designation '
                        'switches can be copied.';
    END IF;

    INSERT INTO designation_statutory_setting (id, designation_id, statutory_category_id, enabled, effective_from, reason)
    SELECT gen_random_uuid(), d.id, epf, FALSE, DATE '2026-01-01', 'Copied from the designation''s PF switch (V72)'
      FROM designation d WHERE NOT d.pf_enabled
    UNION ALL
    SELECT gen_random_uuid(), d.id, esic, FALSE, DATE '2026-01-01', 'Copied from the designation''s ESIC switch (V72)'
      FROM designation d WHERE NOT d.esic_enabled
    UNION ALL
    SELECT gen_random_uuid(), d.id, gratuity, FALSE, DATE '2026-01-01', 'Copied from the designation''s Gratuity switch (V72)'
      FROM designation d WHERE NOT d.gratuity_enabled;
END $$;

-- ---------------------------------------------------------------------------------------------- drop the booleans
ALTER TABLE designation
    DROP COLUMN pf_enabled,
    DROP COLUMN esic_enabled,
    DROP COLUMN gratuity_enabled;
