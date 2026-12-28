-- =============================================================================
-- V94 - Partner module, slice 3: which partner holds which company and which worker.
--
-- A link is one row: "this partner holds this company (or worker) from effective_from until effective_to".
-- Commission (Phase 2) will ask "who held company C on the day its invoice was paid?" - these rows answer it.
-- No money moves in this slice.
--
--   1. partner_company_link - the partner who onboarded / now holds a company
--   2. partner_worker_link  - the partner who sourced / now holds a worker
--   3. permission partner.manage_links
--
-- effective_to is EXCLUSIVE: a link closed on 10 March covers up to 9 March, and the link that replaces it
-- (a transfer) starts on 10 March, so on any date at most one partner holds a company or worker. NULL means
-- "still current". Rows are never deleted or reopened: together they are the history.
--
-- Rules the database itself enforces (the services check them first, with friendly messages):
--   * at most one CURRENT link per company / worker            (uq_*_current)
--   * a company / worker is ONBOARDED only once in its life     (uq_*_onboarding)
--   * a link can be transferred only once (no double transfer)  (uq_*_previous)
-- Only adds tables and one permission, so an older app version still running during a deploy ignores them.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. partner_company_link
-- -----------------------------------------------------------------------------
CREATE TABLE partner_company_link (
    id                 UUID         PRIMARY KEY,
    partner_id         UUID         NOT NULL REFERENCES partner (id) ON DELETE RESTRICT,
    company_id         UUID         NOT NULL REFERENCES company (id) ON DELETE RESTRICT,
    -- ONBOARDING = the partner brought the company to ATW; TRANSFER = handed over from another partner.
    origin             VARCHAR(20)  NOT NULL,
    previous_link_id   UUID         REFERENCES partner_company_link (id) ON DELETE RESTRICT,
    effective_from     DATE         NOT NULL,
    effective_to       DATE,
    -- Optional note at onboarding; for a transfer, the transfer reason.
    note               VARCHAR(500),
    end_type           VARCHAR(20),
    end_reason         VARCHAR(500),
    linked_by_admin_id UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    ended_by_admin_id  UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    ended_at           TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by         VARCHAR(100) DEFAULT 'system',
    updated_by         VARCHAR(100),
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_partner_company_link_origin CHECK (origin IN ('ONBOARDING', 'TRANSFER')),
    -- A transfer always points back to the link it replaced; an onboarding never does.
    CONSTRAINT chk_partner_company_link_previous CHECK ((origin = 'TRANSFER') = (previous_link_id IS NOT NULL)),
    CONSTRAINT chk_partner_company_link_dates CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT chk_partner_company_link_end_type CHECK (end_type IS NULL OR end_type IN ('TRANSFERRED', 'ENDED')),
    -- A closed link always says how, why and when it closed; a current one says none of it.
    CONSTRAINT chk_partner_company_link_closed CHECK (
        (effective_to IS NULL AND end_type IS NULL AND end_reason IS NULL AND ended_at IS NULL)
        OR (effective_to IS NOT NULL AND end_type IS NOT NULL AND end_reason IS NOT NULL AND ended_at IS NOT NULL))
);
CREATE UNIQUE INDEX uq_partner_company_link_current ON partner_company_link (company_id) WHERE effective_to IS NULL;
CREATE UNIQUE INDEX uq_partner_company_link_onboarding ON partner_company_link (company_id) WHERE origin = 'ONBOARDING';
CREATE UNIQUE INDEX uq_partner_company_link_previous ON partner_company_link (previous_link_id)
    WHERE previous_link_id IS NOT NULL;
-- "This partner's current links" (lists, counts, the terminate guard).
CREATE INDEX idx_partner_company_link_partner_current ON partner_company_link (partner_id) WHERE effective_to IS NULL;
CREATE INDEX idx_partner_company_link_partner_from ON partner_company_link (partner_id, effective_from DESC);
-- A company's partner history.
CREATE INDEX idx_partner_company_link_company ON partner_company_link (company_id);

-- -----------------------------------------------------------------------------
-- 2. partner_worker_link (same shape, worker_id instead of company_id)
-- -----------------------------------------------------------------------------
CREATE TABLE partner_worker_link (
    id                 UUID         PRIMARY KEY,
    partner_id         UUID         NOT NULL REFERENCES partner (id) ON DELETE RESTRICT,
    worker_id          UUID         NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    origin             VARCHAR(20)  NOT NULL,
    previous_link_id   UUID         REFERENCES partner_worker_link (id) ON DELETE RESTRICT,
    effective_from     DATE         NOT NULL,
    effective_to       DATE,
    note               VARCHAR(500),
    end_type           VARCHAR(20),
    end_reason         VARCHAR(500),
    linked_by_admin_id UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    ended_by_admin_id  UUID         REFERENCES admin_user (id) ON DELETE SET NULL,
    ended_at           TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by         VARCHAR(100) DEFAULT 'system',
    updated_by         VARCHAR(100),
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_partner_worker_link_origin CHECK (origin IN ('ONBOARDING', 'TRANSFER')),
    CONSTRAINT chk_partner_worker_link_previous CHECK ((origin = 'TRANSFER') = (previous_link_id IS NOT NULL)),
    CONSTRAINT chk_partner_worker_link_dates CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT chk_partner_worker_link_end_type CHECK (end_type IS NULL OR end_type IN ('TRANSFERRED', 'ENDED')),
    CONSTRAINT chk_partner_worker_link_closed CHECK (
        (effective_to IS NULL AND end_type IS NULL AND end_reason IS NULL AND ended_at IS NULL)
        OR (effective_to IS NOT NULL AND end_type IS NOT NULL AND end_reason IS NOT NULL AND ended_at IS NOT NULL))
);
CREATE UNIQUE INDEX uq_partner_worker_link_current ON partner_worker_link (worker_id) WHERE effective_to IS NULL;
CREATE UNIQUE INDEX uq_partner_worker_link_onboarding ON partner_worker_link (worker_id) WHERE origin = 'ONBOARDING';
CREATE UNIQUE INDEX uq_partner_worker_link_previous ON partner_worker_link (previous_link_id)
    WHERE previous_link_id IS NOT NULL;
CREATE INDEX idx_partner_worker_link_partner_current ON partner_worker_link (partner_id) WHERE effective_to IS NULL;
CREATE INDEX idx_partner_worker_link_partner_from ON partner_worker_link (partner_id, effective_from DESC);
CREATE INDEX idx_partner_worker_link_worker ON partner_worker_link (worker_id);

-- -----------------------------------------------------------------------------
-- 3. Permission (granted to no role - Super Admin passes every check; roles are built in the admin UI)
-- -----------------------------------------------------------------------------
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'partner.manage_links', 'partner', 'manage_links',
     'Onboard, transfer and end partner company and worker links');
