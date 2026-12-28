-- =============================================================================
-- V92 - Partner module, slice 2: the partner core.
--
-- A partner is one individual person (never a firm) who onboards companies and workers and earns a
-- commission from ATW's service fee (spec section 12). This slice stores who the partner is and where
-- they stand:
--   1. partner                  - the person + their approval lifecycle
--   2. partner_address          - up to one PERMANENT and one CURRENT address (like worker_address)
--   3. partner_kyc              - Aadhaar + PAN, encrypted, one person = one partner forever
--   4. partner_bank_detail      - where commission payouts will go, encrypted account number
--   5. partner_status_history   - append-only audit trail of status changes (like company_status_history)
--   6. partner_rule_assignment  - which commission rule (V91) applies from which date
--
-- A partner is never deleted (there is no deleted_at): money will be attached to partners from Phase 2,
-- so REJECTED and TERMINATED are the end states instead.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. partner
-- -----------------------------------------------------------------------------
CREATE TABLE partner (
    id                    UUID         PRIMARY KEY,
    -- Human-facing code PRT0000001 from partner_code_seq (formatted in PartnerService), never a join key.
    partner_code          VARCHAR(20)  NOT NULL,
    full_name             VARCHAR(150) NOT NULL,
    mobile_number         VARCHAR(20)  NOT NULL,
    -- Required: it becomes the partner's login id in slice 5. Always stored lowercase.
    email                 VARCHAR(320) NOT NULL,
    work_experience_years INT,
    status                VARCHAR(30)  NOT NULL DEFAULT 'PENDING_APPROVAL',
    -- The reason given for the latest status change (the full history lives in partner_status_history).
    status_reason         VARCHAR(500),
    -- First time the partner was approved. Never changes after that.
    approved_at           TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by            VARCHAR(100) DEFAULT 'system',
    updated_by            VARCHAR(100),
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_partner_code UNIQUE (partner_code),
    CONSTRAINT chk_partner_email_lowercase CHECK (email = lower(email)),
    -- Same limits as worker's work experience (@Min(0) @Max(70)).
    CONSTRAINT chk_partner_work_experience CHECK (work_experience_years IS NULL OR work_experience_years BETWEEN 0 AND 70),
    CONSTRAINT chk_partner_status CHECK (status IN ('PENDING_APPROVAL', 'ACTIVE', 'SUSPENDED', 'REJECTED', 'TERMINATED')),
    -- ACTIVE, SUSPENDED and TERMINATED can only be reached through an approval, and PENDING_APPROVAL /
    -- REJECTED never can - so approved_at is set exactly for those three statuses (see PartnerStatus).
    CONSTRAINT chk_partner_approved_at CHECK ((status IN ('ACTIVE', 'SUSPENDED', 'TERMINATED')) = (approved_at IS NOT NULL))
);
CREATE INDEX idx_partner_status ON partner (status);
CREATE INDEX idx_partner_created_at ON partner (created_at DESC);

-- One live partner per mobile number / email. A TERMINATED partner (final state) frees them; a REJECTED
-- one does not, because it can still be resubmitted.
CREATE UNIQUE INDEX uq_partner_mobile_number_live ON partner (mobile_number) WHERE status <> 'TERMINATED';
CREATE UNIQUE INDEX uq_partner_email_live ON partner (email) WHERE status <> 'TERMINATED';

-- Backs partner_code (PRT + 7-digit zero-padded value) - same mechanism as company_code_seq (V37).
CREATE SEQUENCE partner_code_seq START WITH 1 INCREMENT BY 1;

-- -----------------------------------------------------------------------------
-- 2. partner_address
-- -----------------------------------------------------------------------------
-- Same shape as worker_address (V22) and the shared Address embeddable, but stricter: a saved address is
-- always complete (line1, state, city, pincode required). Plain text by the same decision as every other
-- address table. The "city belongs to state" rule is checked in PartnerAddressService.
CREATE TABLE partner_address (
    id                UUID         PRIMARY KEY,
    partner_id        UUID         NOT NULL REFERENCES partner (id) ON DELETE CASCADE,
    address_type      VARCHAR(20)  NOT NULL,
    line1             VARCHAR(255) NOT NULL,
    line2             VARCHAR(255),
    state_id          UUID         NOT NULL REFERENCES state (id) ON DELETE RESTRICT,
    city_id           UUID         NOT NULL REFERENCES city (id) ON DELETE RESTRICT,
    pincode           VARCHAR(10)  NOT NULL,
    latitude          DOUBLE PRECISION,
    longitude         DOUBLE PRECISION,
    formatted_address VARCHAR(500),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by        VARCHAR(100) DEFAULT 'system',
    updated_by        VARCHAR(100),
    version           BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_partner_address_partner_type UNIQUE (partner_id, address_type),
    CONSTRAINT chk_partner_address_type CHECK (address_type IN ('PERMANENT', 'CURRENT'))
);
CREATE INDEX idx_partner_address_state_id ON partner_address (state_id);
CREATE INDEX idx_partner_address_city_id ON partner_address (city_id);

-- -----------------------------------------------------------------------------
-- 3. partner_kyc (one row per partner)
-- -----------------------------------------------------------------------------
-- aadhaar_number / pan_number hold AES-256-GCM ciphertext (PartnerEncryptedStringConverter, key
-- PARTNER_PII_ENCRYPTION_KEY). The *_hash columns are an HMAC of the normalized number: they let us find
-- duplicates without decrypting anything. They are unique across ALL partners ever (not only live ones),
-- so one person can only ever be one partner. A separate table keeps list pages from ever loading or
-- decrypting these numbers.
CREATE TABLE partner_kyc (
    id                   UUID         PRIMARY KEY,
    partner_id           UUID         NOT NULL REFERENCES partner (id) ON DELETE CASCADE,
    aadhaar_number       VARCHAR(255) NOT NULL,
    aadhaar_number_hash  VARCHAR(64)  NOT NULL,
    pan_number           VARCHAR(255) NOT NULL,
    pan_number_hash      VARCHAR(64)  NOT NULL,
    -- Both reset whenever a number changes; approval requires verified_at to be set.
    verified_at          TIMESTAMPTZ,
    verified_by_admin_id UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by           VARCHAR(100) DEFAULT 'system',
    updated_by           VARCHAR(100),
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_partner_kyc_partner UNIQUE (partner_id),
    CONSTRAINT uq_partner_kyc_aadhaar_hash UNIQUE (aadhaar_number_hash),
    CONSTRAINT uq_partner_kyc_pan_hash UNIQUE (pan_number_hash)
);

-- -----------------------------------------------------------------------------
-- 4. partner_bank_detail (one row per partner, optional until payouts exist)
-- -----------------------------------------------------------------------------
-- account_number is AES-256-GCM ciphertext (same key as partner_kyc). verification_method says HOW it was
-- verified: PENNY_DROP = a real check through the bank-verification provider (verification_ref keeps the
-- provider's reference), PASSBOOK = an admin checked the passbook. Any change to the details clears the
-- verification and starts a new 24-hour payout hold (spec 12.1) - Phase 2 payouts will respect it.
CREATE TABLE partner_bank_detail (
    id                   UUID         PRIMARY KEY,
    partner_id           UUID         NOT NULL REFERENCES partner (id) ON DELETE CASCADE,
    account_holder_name  VARCHAR(150) NOT NULL,
    bank_name            VARCHAR(150) NOT NULL,
    account_number       VARCHAR(255) NOT NULL,
    ifsc_code            VARCHAR(15)  NOT NULL,
    verification_method  VARCHAR(20),
    verification_ref     VARCHAR(255),
    verified_at          TIMESTAMPTZ,
    verified_by_admin_id UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    payout_hold_until    TIMESTAMPTZ  NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by           VARCHAR(100) DEFAULT 'system',
    updated_by           VARCHAR(100),
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_partner_bank_detail_partner UNIQUE (partner_id),
    CONSTRAINT chk_partner_bank_detail_method CHECK (verification_method IS NULL OR verification_method IN ('PENNY_DROP', 'PASSBOOK')),
    -- A method without a time (or the reverse) would be a half-finished verification.
    CONSTRAINT chk_partner_bank_detail_verified_pair CHECK ((verification_method IS NULL) = (verified_at IS NULL))
);

-- -----------------------------------------------------------------------------
-- 5. partner_status_history
-- -----------------------------------------------------------------------------
-- Append-only, mirrors company_status_history (V37) exactly, including the admin email snapshot.
CREATE TABLE partner_status_history (
    id                     UUID        PRIMARY KEY,
    partner_id             UUID        NOT NULL REFERENCES partner (id) ON DELETE CASCADE,
    from_status            VARCHAR(30),
    to_status              VARCHAR(30) NOT NULL,
    reason                 VARCHAR(500),
    changed_by_admin_id    UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    changed_by_admin_email VARCHAR(320),
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by             VARCHAR(100) DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT      NOT NULL DEFAULT 0
);
CREATE INDEX idx_partner_status_history_partner_id_created_at ON partner_status_history (partner_id, created_at DESC);

-- -----------------------------------------------------------------------------
-- 6. partner_rule_assignment
-- -----------------------------------------------------------------------------
-- Effective-dated, like payroll_rate: "the partner's rule on date D" = the latest ACTIVE row with
-- effective_from <= D. So a future change needs no scheduled job - it simply starts applying on its date.
-- Every partner gets one row at registration (the default rule, from the registration date). Rows are
-- never deleted; a change that has not started yet can be cancelled (status INACTIVE + cancelled_*).
CREATE TABLE partner_rule_assignment (
    id                    UUID         PRIMARY KEY,
    partner_id            UUID         NOT NULL REFERENCES partner (id) ON DELETE CASCADE,
    commission_rule_id    UUID         NOT NULL REFERENCES partner_commission_rule (id) ON DELETE RESTRICT,
    effective_from        DATE         NOT NULL,
    status                VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    reason                VARCHAR(500),
    assigned_by_admin_id  UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    cancelled_at          TIMESTAMPTZ,
    cancelled_by_admin_id UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    cancel_reason         VARCHAR(500),
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by            VARCHAR(100) DEFAULT 'system',
    updated_by            VARCHAR(100),
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_partner_rule_assignment_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    -- INACTIVE means "cancelled", and a cancelled row always says when.
    CONSTRAINT chk_partner_rule_assignment_cancelled CHECK ((status = 'INACTIVE') = (cancelled_at IS NOT NULL))
);
-- At most one live assignment per partner per start date - also the backstop for two admins racing.
CREATE UNIQUE INDEX uq_partner_rule_assignment_active_date
    ON partner_rule_assignment (partner_id, effective_from) WHERE status = 'ACTIVE';
CREATE INDEX idx_partner_rule_assignment_partner_effective ON partner_rule_assignment (partner_id, effective_from DESC);
CREATE INDEX idx_partner_rule_assignment_rule ON partner_rule_assignment (commission_rule_id);

-- -----------------------------------------------------------------------------
-- 7. Permissions (granted to no role - Super Admin bypasses every check; roles are built in the admin UI)
-- -----------------------------------------------------------------------------
-- partner.view came with V91. Changing a partner's commission rule stays Super-Admin-only (no code here).
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'partner.create', 'partner', 'create', 'Create partners'),
    (gen_random_uuid(), 'partner.edit', 'partner', 'edit', 'Edit partner profile, addresses, KYC and bank details'),
    (gen_random_uuid(), 'partner.verify', 'partner', 'verify', 'Verify partner KYC and bank details'),
    (gen_random_uuid(), 'partner.manage_status', 'partner', 'manage_status', 'Approve, reject, suspend, reinstate and terminate partners'),
    (gen_random_uuid(), 'partner.view_sensitive', 'partner', 'view_sensitive', 'View unmasked partner Aadhaar, PAN and bank account numbers'),
    (gen_random_uuid(), 'partner.export', 'partner', 'export', 'Export partners to Excel');
