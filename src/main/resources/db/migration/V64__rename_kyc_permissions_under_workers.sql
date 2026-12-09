-- Moves the three remaining kyc.* permission codes under the workers module, so the RBAC permission
-- matrix groups "View/submit worker KYC" and "View unmasked KYC numbers" together with the rest of
-- Worker instead of as an unrelated-looking separate "kyc" group. Pure UPDATE, not drop+recreate -
-- existing admin_role_permission rows (which reference permission.id, never permission.code) are
-- completely unaffected; any role already holding one of these permissions keeps holding it under its
-- new code, with no reassignment needed. kyc.review was already removed from the catalog in
-- V31__permission_catalog_cleanup.sql and is not touched here.
--
-- Note: the `kyc` Java package/module (in.anytimework.atwbackend.kyc) itself is unchanged - this only
-- relabels how these permissions are grouped/displayed in the admin-facing RBAC screens.
UPDATE admin_permission SET code = 'workers.kyc.view', module = 'workers', action = 'kyc.view'
    WHERE code = 'kyc.view';
UPDATE admin_permission SET code = 'workers.kyc.submit', module = 'workers', action = 'kyc.submit'
    WHERE code = 'kyc.submit';
UPDATE admin_permission SET code = 'workers.kyc.view_sensitive', module = 'workers', action = 'kyc.view_sensitive'
    WHERE code = 'kyc.view_sensitive';
