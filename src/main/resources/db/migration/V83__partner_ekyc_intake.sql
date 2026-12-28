-- =============================================================================
-- V83 - Partner module, slice 2b: two ways to add a partner.
--
-- Like a worker, a partner can now be added in two ways from the admin panel:
--   A. Aadhaar e-KYC: an SMS OTP proves the mobile number, an Aadhaar OTP (through the kyc module's
--      AadhaarKycPort) returns the UIDAI-verified name, date of birth, gender, father's name and address.
--      The name and date of birth are then LOCKED: the server takes them from the verification.
--   B. Manual: the admin types everything (the slice 2 form).
--
-- This migration:
--   1. partner      - date of birth + gender (required for every partner, both ways), father's name
--                     (optional), when the mobile number was proven by OTP; email becomes optional
--   2. partner_kyc  - marks an Aadhaar number that was verified by e-KYC (the admin still checks the PAN
--                     with "Verify KYC" before approval)
--   3. partner_mobile_otp            - the SMS codes (hash only), short-lived
--   4. partner_aadhaar_verification  - one Aadhaar e-KYC attempt, short-lived
--
-- Tables 3 and 4 are staging data for one registration (minutes, not a permanent record). The partner's
-- permanent data is copied into partner/partner_kyc at registration; the staged personal data is then wiped.
--
-- DATE OF BIRTH and GENDER are NOT NULL: this migration needs an empty partner table. That holds in every
-- shared environment, because V81-V83 are deployed together; local databases that already had test partners
-- were reset by hand (2026-12-24, with the developer's approval).
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. partner
-- -----------------------------------------------------------------------------
ALTER TABLE partner
    -- "At least 18 years old" is checked by the application (an age check needs today's date, which a
    -- CHECK constraint must not use).
    ADD COLUMN date_of_birth      DATE         NOT NULL,
    ADD COLUMN gender             VARCHAR(10)  NOT NULL,
    -- Optional. From e-KYC it arrives as UIDAI's "care of" text (e.g. "S/O: Ramesh Patel"); the admin may edit it.
    ADD COLUMN father_name        VARCHAR(150),
    -- Set when the mobile number was proven with an SMS OTP (e-KYC registration); cleared when it changes.
    ADD COLUMN mobile_verified_at TIMESTAMPTZ,
    -- Same three values as worker.gender.
    ADD CONSTRAINT chk_partner_gender CHECK (gender IN ('MALE', 'FEMALE', 'OTHER'));

-- Email is optional now (the partner portal will log in with the mobile number + SMS OTP). When given it is
-- still lowercase (chk_partner_email_lowercase) and unique among live partners (uq_partner_email_live):
-- NULLs never collide in a unique index, so any number of partners can have no email.
ALTER TABLE partner ALTER COLUMN email DROP NOT NULL;

-- -----------------------------------------------------------------------------
-- 2. partner_kyc
-- -----------------------------------------------------------------------------
-- When the Aadhaar number was confirmed by a live e-KYC check, and the provider's reference for it (for
-- disputes with the provider). Cleared when the Aadhaar number, the name or the date of birth is edited
-- later, because e-KYC proved the old values. Separate from verified_at/verified_by_admin_id, which is the
-- admin's "Verify KYC" (still required before approval: the admin checks the PAN).
ALTER TABLE partner_kyc
    ADD COLUMN aadhaar_ekyc_verified_at TIMESTAMPTZ,
    ADD COLUMN aadhaar_ekyc_reference   VARCHAR(255),
    ADD CONSTRAINT chk_partner_kyc_ekyc_pair
        CHECK ((aadhaar_ekyc_verified_at IS NULL) = (aadhaar_ekyc_reference IS NULL));

-- -----------------------------------------------------------------------------
-- 3. partner_mobile_otp
-- -----------------------------------------------------------------------------
-- One SMS code. Only a one-way hash of the code is stored (BCrypt, like every other OTP in the system).
-- Life of a row: sent -> verified (correct code within 10 minutes, at most 5 tries) -> consumed (used by
-- one registration, within 60 minutes of being verified). purpose says what the code is for: INTAKE =
-- registering a partner; slice 5 (partner portal login) will add LOGIN.
CREATE TABLE partner_mobile_otp (
    id                     UUID         PRIMARY KEY,
    purpose                VARCHAR(20)  NOT NULL,
    mobile_number          VARCHAR(20)  NOT NULL,
    code_hash              VARCHAR(100) NOT NULL,
    expires_at             TIMESTAMPTZ  NOT NULL,
    attempts               INT          NOT NULL DEFAULT 0,
    verified_at            TIMESTAMPTZ,
    consumed_at            TIMESTAMPTZ,
    consumed_by_partner_id UUID         REFERENCES partner (id) ON DELETE CASCADE,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by             VARCHAR(100) DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_partner_mobile_otp_purpose CHECK (purpose IN ('INTAKE')),
    CONSTRAINT chk_partner_mobile_otp_attempts CHECK (attempts >= 0),
    -- A code can only be used after it was verified, and "used" always says by which partner.
    CONSTRAINT chk_partner_mobile_otp_consumed_verified CHECK (consumed_at IS NULL OR verified_at IS NOT NULL),
    CONSTRAINT chk_partner_mobile_otp_consumed_pair CHECK ((consumed_at IS NULL) = (consumed_by_partner_id IS NULL))
);

-- -----------------------------------------------------------------------------
-- 4. partner_aadhaar_verification
-- -----------------------------------------------------------------------------
-- One Aadhaar e-KYC attempt (OTP_SENT -> VERIFIED, or FAILED after 3 wrong OTPs / under 18 / unusable name).
-- aadhaar_number is AES-256-GCM ciphertext (partner key, like partner_kyc) and is WIPED (set to NULL) as
-- soon as the attempt fails or is used by a registration; the hash stays for the audit trail.
-- verified_full_name / verified_date_of_birth are the LOCKED values the registration copies into partner;
-- they are wiped on use too. Gender, father's name and address are never stored here: they are only
-- returned to the admin's form, which may change them.
CREATE TABLE partner_aadhaar_verification (
    id                     UUID         PRIMARY KEY,
    aadhaar_number         VARCHAR(255),
    aadhaar_number_hash    VARCHAR(64)  NOT NULL,
    provider_reference_id  VARCHAR(255) NOT NULL,
    status                 VARCHAR(20)  NOT NULL DEFAULT 'OTP_SENT',
    expires_at             TIMESTAMPTZ  NOT NULL,
    attempts               INT          NOT NULL DEFAULT 0,
    consent_given_at       TIMESTAMPTZ  NOT NULL,
    consent_ip             VARCHAR(45),
    verified_at            TIMESTAMPTZ,
    verified_full_name     VARCHAR(150),
    verified_date_of_birth DATE,
    consumed_at            TIMESTAMPTZ,
    consumed_by_partner_id UUID         REFERENCES partner (id) ON DELETE CASCADE,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by             VARCHAR(100) DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_partner_aadhaar_verification_status CHECK (status IN ('OTP_SENT', 'VERIFIED', 'FAILED')),
    CONSTRAINT chk_partner_aadhaar_verification_attempts CHECK (attempts >= 0),
    -- VERIFIED always says when; no other status has a verification time.
    CONSTRAINT chk_partner_aadhaar_verification_verified_at CHECK ((status = 'VERIFIED') = (verified_at IS NOT NULL)),
    -- Only a successful verification can be used, and "used" always says by which partner.
    CONSTRAINT chk_partner_aadhaar_verification_consumed_verified CHECK (consumed_at IS NULL OR status = 'VERIFIED'),
    CONSTRAINT chk_partner_aadhaar_verification_consumed_pair CHECK ((consumed_at IS NULL) = (consumed_by_partner_id IS NULL))
);
