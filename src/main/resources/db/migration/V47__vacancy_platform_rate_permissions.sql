-- V47__vacancy_platform_rate_permissions.sql
-- Permission catalog for the new `vacancy` module. Deliberately NOT
-- auto-granted to any admin_role_permission row - same precedent as every other fresh module/action
-- added in this codebase (V35, V37, V31's workers.view_bank_details/faceauth.identify): super-admin
-- bypass covers access until a human deliberately assigns these via the Roles screen.
--
-- `vacancy` previously existed in the legacy-ported catalog (vacancy.view/create/edit/delete/
-- toggle_status/view_applied_workers/add_worker/manage_worker_status/attendance) and was deleted in
-- V31__permission_catalog_cleanup.sql because the module did not exist yet at the time. This is a
-- genuine fresh start with a different, Phase-1-designed action set - not a restore of those old rows
-- (no code collision: that DELETE already removed them, so re-inserting 'vacancy.view' etc. here is
-- safe and conflict-free).
--
-- Only vacancy.view / vacancy.create / vacancy.edit / vacancy.delete / vacancy.publish /
-- vacancy.manage_field_config are wired to a real endpoint this phase. vacancy.view_applicants,
-- vacancy.assign_worker, and vacancy.cancel are seeded now but deliberately left unwired - they guard
-- the direct-assign, applicant-visibility, and cancellation endpoints that are explicitly Phase 2,
-- not this round (same "seed the intended catalog early, wire it later" precedent as
-- minimum_wage.delete - see MinimumWageRateService's own Javadoc).
INSERT INTO admin_permission (id, code, module, action, label) VALUES
    (gen_random_uuid(), 'vacancy.view', 'vacancy', 'view', 'View vacancies'),
    (gen_random_uuid(), 'vacancy.create', 'vacancy', 'create', 'Create a draft vacancy'),
    (gen_random_uuid(), 'vacancy.edit', 'vacancy', 'edit', 'Edit a vacancy'),
    (gen_random_uuid(), 'vacancy.delete', 'vacancy', 'delete', 'Delete a draft vacancy'),
    (gen_random_uuid(), 'vacancy.publish', 'vacancy', 'publish', 'Publish a draft vacancy'),
    (gen_random_uuid(), 'vacancy.view_applicants', 'vacancy', 'view_applicants',
     'View the workers who applied to or were assigned a vacancy'),
    (gen_random_uuid(), 'vacancy.assign_worker', 'vacancy', 'assign_worker',
     'Directly assign a worker to a published vacancy'),
    (gen_random_uuid(), 'vacancy.cancel', 'vacancy', 'cancel', 'Cancel a published vacancy'),
    (gen_random_uuid(), 'vacancy.manage_field_config', 'vacancy', 'manage_field_config',
     'Manage per-vacancy-type dynamic field visibility and defaults');
