-- V59__uniform_masterdata.sql
-- New "uniform" module, catalog half: dress_type (classification) and uniform_item (the ATW-admin-priced
-- catalog itself) - requirement #10's "master price list/catalog", alongside other admin masters like
-- designations/skills.

-- dress_type: admin-manageable classification (Shirt, Trousers, Cap, ...). Deliberately NO generated
-- `code` column (unlike skill_category/industry/designation) - this is a small, admin-curated reference
-- list with no external report/import process that needs a stable short code to key off of.
CREATE TABLE dress_type (
    id         UUID         PRIMARY KEY,
    name       VARCHAR(100) NOT NULL,
    status     VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by VARCHAR(100) DEFAULT 'system',
    updated_by VARCHAR(100),
    version    BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_dress_type_name UNIQUE (name)
);

-- uniform_item: the ATW-admin-priced catalog (requirement #4 - priced by ATW admin, never the company).
-- dress_type_id is a same-module reference but still a real FK (ON DELETE RESTRICT - a dress type still
-- used by a catalog item cannot be removed; retire the items first or deactivate the dress type instead),
-- kept as a plain UUID column on the Java entity rather than a JPA relationship, this codebase's standing
-- cross-reference convention even within one module. name is unique only WITHIN its dress_type (two
-- different dress types may each have an item literally named "Standard") - mirrors Skill's own
-- per-parent-scoped uniqueness against designation_id.
CREATE TABLE uniform_item (
    id            UUID           PRIMARY KEY,
    name          VARCHAR(150)   NOT NULL,
    dress_type_id UUID           NOT NULL REFERENCES dress_type (id) ON DELETE RESTRICT,
    price         NUMERIC(10, 2) NOT NULL,
    status        VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by    VARCHAR(100)   DEFAULT 'system',
    updated_by    VARCHAR(100),
    version       BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_uniform_item_dress_type_name UNIQUE (dress_type_id, name),
    CONSTRAINT chk_uniform_item_price_positive CHECK (price > 0)
);
CREATE INDEX idx_uniform_item_dress_type_id ON uniform_item (dress_type_id);

-- Seed: a small starter set of dress types - trivially extensible via the catalog API itself afterward.
INSERT INTO dress_type (id, name, status, created_at, updated_at, created_by, version) VALUES
    (gen_random_uuid(), 'Shirt', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'Trousers', 'ACTIVE', now(), now(), 'system', 0),
    (gen_random_uuid(), 'Cap', 'ACTIVE', now(), now(), 'system', 0);
