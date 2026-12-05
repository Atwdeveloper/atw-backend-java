-- V62__uniform_permissions.sql
-- Permission catalog for the new `uniform` module. Deliberately NOT auto-granted to any
-- admin_role_permission row - same precedent as every other fresh module/action added in this codebase
-- (V47, V49): super-admin bypass covers access until a human deliberately assigns these via the Roles
-- screen.
--
-- `uniform_catalog.*` covers BOTH dress_type and uniform_item CRUD under one namespace - the same admin
-- staff manage both together, a deliberate simplification over a stricter 1:1 masterdata-entity-per-
-- permission split (see the implementation plan).
--
-- No `uniform_setting.edit`/`.create` permission row exists at all - the settings create/status-toggle
-- endpoints are gated purely by `@authz.isSuperAdmin()` (no bypassable permission code), the exact same
-- precedent AdminDesignationController's `statutory-settings` endpoint already establishes: these settings
-- change the free-uniform cost/eligibility rule for every worker platform-wide, not just one row.
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'uniform_catalog.view', 'uniform_catalog', 'view', 'View uniform dress types and catalog items'),
    (gen_random_uuid(), 'uniform_catalog.create', 'uniform_catalog', 'create', 'Create a dress type or catalog item'),
    (gen_random_uuid(), 'uniform_catalog.edit', 'uniform_catalog', 'edit', 'Edit a dress type or catalog item'),
    (gen_random_uuid(), 'uniform_catalog.toggle_status', 'uniform_catalog', 'toggle_status', 'Activate or deactivate a dress type or catalog item'),
    (gen_random_uuid(), 'uniform_catalog.delete', 'uniform_catalog', 'delete', 'Delete a dress type or catalog item'),
    (gen_random_uuid(), 'uniform_order.view', 'uniform_order', 'view', 'View worker uniform eligibility and orders'),
    (gen_random_uuid(), 'uniform_order.place', 'uniform_order', 'place', 'Place a uniform order on behalf of a worker'),
    (gen_random_uuid(), 'uniform_order.approve', 'uniform_order', 'approve', 'Approve a uniform order'),
    (gen_random_uuid(), 'uniform_order.dispatch', 'uniform_order', 'dispatch', 'Mark a uniform order dispatched'),
    (gen_random_uuid(), 'uniform_order.mark_received', 'uniform_order', 'mark_received', 'Record a worker''s confirmation that a uniform order was received'),
    (gen_random_uuid(), 'uniform_order.cancel', 'uniform_order', 'cancel', 'Cancel a uniform order'),
    (gen_random_uuid(), 'uniform_setting.view', 'uniform_setting', 'view', 'View uniform program settings');
