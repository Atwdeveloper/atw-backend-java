-- V91__partner_commission_rule.sql
-- New "partner" module, slice 1 of 5: the commission-rule catalog.
--
-- A partner (spec section 12, "agent") onboards companies and workers and earns a share of ATW's service
-- fee on both sides. A commission rule is a NAMED PLAN holding those two shares. Exactly one rule is the
-- DEFAULT: every newly registered partner is bound to the default rule (no default -> no registration,
-- spec 12.7). Partners themselves, and which rule each partner is on from which date, arrive in the next
-- slice (V92: partner + partner_rule_assignment); nothing in this migration depends on them.
--
-- IMMUTABLE commercial terms: company_share_percent / worker_share_percent / monthly_cap_per_company have
-- no setter on the Java entity. A change of terms is always a NEW rule (then made default and/or applied
-- to partners from a future date in V92), never an UPDATE of an existing one - so a rule row doubles as
-- its own snapshot and a past commission can always be re-explained from the rule it was computed with.
-- Only name/description (labels) and status/is_default (lifecycle) ever change. No seed row: the business
-- numbers are entered by a Super Admin through the API, never hard-coded here.
-- ================================================================================================
CREATE TABLE partner_commission_rule (
    id                       UUID          PRIMARY KEY,
    name                     VARCHAR(100)  NOT NULL,
    description              VARCHAR(500),
    -- Percent of ATW's service fee (ex-GST) on an invoice. The exact base and payout timing are
    -- implemented with the commission ledger once Billing exists (Phase 2); spec 12.3 pilot = 10 / 10.
    company_share_percent    NUMERIC(5, 2) NOT NULL,
    worker_share_percent     NUMERIC(5, 2) NOT NULL,
    -- Hard cap, in rupees, on the commission earned from ONE company in ONE month (spec 12.3).
    -- NULL = no cap.
    monthly_cap_per_company  NUMERIC(12, 2),
    is_default               BOOLEAN       NOT NULL DEFAULT FALSE,
    status                   VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    created_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by               VARCHAR(100)  DEFAULT 'system',
    updated_by               VARCHAR(100),
    version                  BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_partner_commission_rule_company_share CHECK (company_share_percent BETWEEN 0 AND 100),
    CONSTRAINT chk_partner_commission_rule_worker_share CHECK (worker_share_percent BETWEEN 0 AND 100),
    -- Both shares come out of the same service fee, so together they can never exceed all of it.
    CONSTRAINT chk_partner_commission_rule_total_share CHECK (company_share_percent + worker_share_percent <= 100),
    CONSTRAINT chk_partner_commission_rule_cap_positive CHECK (monthly_cap_per_company IS NULL OR monthly_cap_per_company > 0),
    CONSTRAINT chk_partner_commission_rule_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    -- New partners are bound to the default rule, so the default must always be usable.
    CONSTRAINT chk_partner_commission_rule_default_active CHECK (NOT is_default OR status = 'ACTIVE')
);

-- Rule names are unique ignoring case ("Standard" and "STANDARD" would confuse admins choosing a rule).
CREATE UNIQUE INDEX uq_partner_commission_rule_name ON partner_commission_rule (lower(name));

-- At most ONE default rule in the whole table: only rows with is_default = TRUE enter this index, and they
-- all share the same key (TRUE), so a second one is a duplicate. Same partial-unique-index mechanism as
-- uq_company_address_primary (V37). PartnerCommissionRuleService.makeDefault switches the flag off on the
-- old default and flushes it BEFORE switching it on for the new one, so it never trips this index itself;
-- the index is the backstop for two Super Admins racing.
CREATE UNIQUE INDEX uq_partner_commission_rule_default ON partner_commission_rule (is_default) WHERE is_default = TRUE;

-- ================================================================================================
-- Permission catalog (identity module owns admin_permission). Granted to no role here - a Super Admin
-- bypasses permission checks and assigns it to roles through the RBAC screens. Commission-rule WRITES are
-- Super-Admin-only (@authz.isSuperAdmin(), no permission code at all); partner.view covers reading rules
-- now and reading partners from V92 on. The remaining partner.* permissions arrive with their slices.
-- ================================================================================================
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'partner.view', 'partner', 'view', 'View partners and partner commission rules');
