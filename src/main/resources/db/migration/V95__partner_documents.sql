-- =============================================================================
-- V95 - Partner module, slice 4: a partner's KYC and bank document files.
--
-- One row = "the CURRENT file of this type for this partner". The file itself lives in blob storage through
-- the document module (documents table); this table only points at it. Replacing a file updates the row to
-- the new document and the old file is deleted afterwards, so there is never more than one file per type.
--
--   PAN_CARD       - PAN card image or PDF                              (needed to verify KYC)
--   AADHAAR_FRONT  - Aadhaar front side                                 (needed to verify KYC, unless e-KYC)
--   AADHAAR_BACK   - Aadhaar back side                                  (needed to verify KYC, unless e-KYC)
--   BANK_PASSBOOK  - passbook first page OR a cancelled cheque          (needed to verify the bank by PASSBOOK)
--
-- A new document type needs a one-line change to chk_partner_document_type in a later migration.
-- partner_id CASCADEs like the other partner sub-tables (V92); partners are never deleted by the API.
-- document_id is RESTRICT: a stored file can never be deleted while a partner row still points at it.
-- Only adds a table, so an older app version still running during a deploy ignores it.
-- No new permission: viewing the list uses partner.view, uploading/removing partner.edit, opening a file
-- partner.view_sensitive (the images show the full Aadhaar / PAN number).
-- =============================================================================

CREATE TABLE partner_document (
    id                   UUID         PRIMARY KEY,
    partner_id           UUID         NOT NULL REFERENCES partner (id) ON DELETE CASCADE,
    document_type        VARCHAR(30)  NOT NULL,
    document_id          UUID         NOT NULL REFERENCES documents (id) ON DELETE RESTRICT,
    uploaded_by_admin_id UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    uploaded_at          TIMESTAMPTZ  NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by           VARCHAR(100) DEFAULT 'system',
    updated_by           VARCHAR(100),
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_partner_document_type
        CHECK (document_type IN ('PAN_CARD', 'AADHAAR_FRONT', 'AADHAAR_BACK', 'BANK_PASSBOOK')),
    -- At most one current file per type. Its index also serves "all documents of a partner" (leading column).
    CONSTRAINT uq_partner_document_type UNIQUE (partner_id, document_type),
    -- One stored file belongs to exactly one row.
    CONSTRAINT uq_partner_document_document UNIQUE (document_id)
);
