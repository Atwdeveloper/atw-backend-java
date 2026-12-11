-- V61__uniform_order.sql
-- New "uniform" module, order half: worker_uniform_entitlement (lock anchor + eligibility cache),
-- uniform_order/uniform_order_item (the order itself), uniform_order_status_history (audit trail, mirrors
-- vacancy_status_history), uniform_order_payment (an EXPLICITLY TEMPORARY wallet stub - see
-- UniformOrderPayment.java's own Javadoc; there is no real Wallet module anywhere in this codebase yet).

-- worker_uniform_entitlement: one row per worker - the pessimistic-lock anchor for order placement
-- (prevents two concurrent order-placement calls for the SAME worker from both granting the same free
-- unit) and the cache for the one-time "first eligible" moment (requirement #11's notification-trigger
-- data). Lazily created on a worker's first order attempt / eligibility check, never pre-seeded.
CREATE TABLE worker_uniform_entitlement (
    id                UUID         PRIMARY KEY,
    worker_id         UUID         NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    first_eligible_at TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by        VARCHAR(100) DEFAULT 'system',
    updated_by        VARCHAR(100),
    version           BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_worker_uniform_entitlement_worker_id UNIQUE (worker_id)
);

-- uniform_order: order header (requirement #3). total_amount is the sum of PAID lines only - "is this
-- order paid" is simply total_amount > 0, never a separate redundant boolean. Every *_at/*_by_admin_id
-- pair records one lifecycle transition (requirement #5/#6 - ATW admin only, never a vendor or company).
CREATE TABLE uniform_order (
    id                             UUID           PRIMARY KEY,
    worker_id                      UUID           NOT NULL REFERENCES worker (id) ON DELETE RESTRICT,
    status                         VARCHAR(20)    NOT NULL,
    total_amount                   NUMERIC(10, 2) NOT NULL DEFAULT 0,
    ordered_at                     TIMESTAMPTZ    NOT NULL,
    placed_by_admin_id             UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    approved_by_admin_id           UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    approved_at                    TIMESTAMPTZ,
    dispatched_by_admin_id         UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    dispatched_at                  TIMESTAMPTZ,
    received_recorded_by_admin_id  UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    received_at                    TIMESTAMPTZ,
    cancelled_by_admin_id          UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    cancelled_at                   TIMESTAMPTZ,
    cancellation_reason            VARCHAR(500),
    created_at                     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at                     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by                     VARCHAR(100)   DEFAULT 'system',
    updated_by                     VARCHAR(100),
    version                        BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT chk_uniform_order_total_amount_non_negative CHECK (total_amount >= 0)
);
CREATE INDEX idx_uniform_order_worker_id ON uniform_order (worker_id);
CREATE INDEX idx_uniform_order_status ON uniform_order (status);

-- uniform_order_item: line items. A single admin-REQUESTED line can split into two persisted rows (one
-- free, one paid) so is_free is never ambiguous on one row - see UniformOrderItem.java. Names/price are
-- snapshotted at order time so a later catalog rename/reprice never changes a past order's own record
-- (CLAUDE.md Section 5 - financial/audit history must survive a later reference-data change).
CREATE TABLE uniform_order_item (
    id                       UUID           PRIMARY KEY,
    order_id                 UUID           NOT NULL REFERENCES uniform_order (id) ON DELETE CASCADE,
    uniform_item_id          UUID           NOT NULL REFERENCES uniform_item (id) ON DELETE RESTRICT,
    item_name_snapshot       VARCHAR(150)   NOT NULL,
    dress_type_name_snapshot VARCHAR(100)   NOT NULL,
    size                     VARCHAR(30)    NOT NULL,
    quantity                 INTEGER        NOT NULL,
    is_free                  BOOLEAN        NOT NULL,
    unit_price_snapshot      NUMERIC(10, 2) NOT NULL,
    line_total               NUMERIC(10, 2) NOT NULL,
    created_at               TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by               VARCHAR(100)   DEFAULT 'system',
    updated_by               VARCHAR(100),
    version                  BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT chk_uniform_order_item_quantity_positive CHECK (quantity > 0),
    CONSTRAINT chk_uniform_order_item_line_total_non_negative CHECK (line_total >= 0)
);
CREATE INDEX idx_uniform_order_item_order_id ON uniform_order_item (order_id);
CREATE INDEX idx_uniform_order_item_uniform_item_id ON uniform_order_item (uniform_item_id);

-- uniform_order_status_history: audit trail, mirrors vacancy_status_history exactly (requirement #5/#6).
CREATE TABLE uniform_order_status_history (
    id                     UUID         PRIMARY KEY,
    order_id               UUID         NOT NULL REFERENCES uniform_order (id) ON DELETE CASCADE,
    from_status            VARCHAR(20),
    to_status              VARCHAR(20)  NOT NULL,
    reason                 VARCHAR(500),
    changed_by_admin_id    UUID REFERENCES admin_user (id) ON DELETE SET NULL,
    changed_by_admin_email VARCHAR(320),
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by             VARCHAR(100) DEFAULT 'system',
    updated_by             VARCHAR(100),
    version                BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_uniform_order_status_history_order_id_created_at ON uniform_order_status_history (order_id, created_at DESC);

-- uniform_order_payment: EXPLICITLY TEMPORARY wallet stub (requirement #9 - "linked to a real wallet
-- transaction with its own labeled transaction type Uniform"). wallet_transaction_id is deliberately a
-- bare UUID with NO foreign key - there is no wallet table yet; this column is reserved for when one
-- exists, so a future Wallet module can backfill it without an ALTER. Only ever created for a PAID order.
CREATE TABLE uniform_order_payment (
    id                    UUID           PRIMARY KEY,
    order_id              UUID           NOT NULL REFERENCES uniform_order (id) ON DELETE CASCADE,
    amount                NUMERIC(10, 2) NOT NULL,
    transaction_type      VARCHAR(20)    NOT NULL DEFAULT 'UNIFORM',
    status                VARCHAR(30)    NOT NULL,
    wallet_transaction_id UUID,
    created_at            TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by            VARCHAR(100)   DEFAULT 'system',
    updated_by            VARCHAR(100),
    version               BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_uniform_order_payment_order_id UNIQUE (order_id),
    CONSTRAINT chk_uniform_order_payment_amount_positive CHECK (amount > 0)
);
