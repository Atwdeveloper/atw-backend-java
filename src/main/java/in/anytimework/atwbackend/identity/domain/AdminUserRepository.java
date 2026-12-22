package in.anytimework.atwbackend.identity.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdminUserRepository extends JpaRepository<AdminUser, UUID>, JpaSpecificationExecutor<AdminUser> {

    Optional<AdminUser> findByUsernameIgnoreCaseOrEmailIgnoreCase(String username, String email);

    Optional<AdminUser> findByEmailIgnoreCase(String email);

    boolean existsByUsernameIgnoreCase(String username);

    boolean existsByEmailIgnoreCase(String email);

    /** Distinct permission codes granted to this admin via all its roles. */
    @Query("select distinct p.code from AdminUser a join a.roles r join r.permissions p where a.id = :id")
    List<String> findPermissionCodes(@Param("id") UUID id);

    /** Names of the roles assigned to this admin. */
    @Query("select r.name from AdminUser a join a.roles r where a.id = :id")
    List<String> findRoleNames(@Param("id") UUID id);

    /** Locks the row for update; serializes a security-sensitive write (e.g. password reset) against a concurrent one for the same admin. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AdminUser a where a.id = :id")
    Optional<AdminUser> findByIdForUpdate(@Param("id") UUID id);

    /** Lightweight projection for a per-request security check, avoiding a full entity + lazy role-collection load. */
    @Query("select a.securityVersion as securityVersion, a.status as status from AdminUser a where a.id = :id")
    Optional<SecurityProjection> findSecurityProjectionById(@Param("id") UUID id);

    /** How many admins currently hold this role — used to block deleting a role still in use. */
    long countByRolesId(UUID roleId);

    /** Every admin currently holding this role - used to force a re-login for all of them when the role's permission set changes. */
    List<AdminUser> findAllByRolesId(UUID roleId);

    /** Distinct role ids assigned to at least one admin - backs the staff filter-options endpoint. */
    @Query("select distinct r.id from AdminUser a join a.roles r")
    List<UUID> findDistinctAssignedRoleIds();

    /**
     * True if some OTHER, ACTIVE admin (not {@code excludingAdminId}) is a super-admin - a super-admin implicitly
     * holds every permission (see {@code shared.security.PermissionChecker#has}), so counts as an eligible
     * approver for any permission code. Backs {@code AdminActorLookupService#existsOtherAdminWithPermission}
     * together with {@link #existsOtherAdminWithPermission}. A DISABLED admin can't log in, so never counts (payroll
     * redesign step 1h-2: before, an entry could wait for a second approver who couldn't approve it).
     */
    boolean existsByIdNotAndSuperAdminTrueAndStatus(UUID excludingAdminId, AdminStatus status);

    /** True if some OTHER admin (not {@code excludingAdminId}) in {@code status} directly holds {@code permissionCode} via any assigned role - same join shape as {@link #findPermissionCodes}, just existence-checked for one code instead of listing every code for one admin. */
    @Query("select count(distinct a) > 0 from AdminUser a join a.roles r join r.permissions p "
            + "where a.id <> :excludingAdminId and a.status = :status and p.code = :permissionCode")
    boolean existsOtherAdminWithPermission(@Param("excludingAdminId") UUID excludingAdminId,
                                           @Param("permissionCode") String permissionCode,
                                           @Param("status") AdminStatus status);

    interface SecurityProjection {
        int getSecurityVersion();

        AdminStatus getStatus();
    }
}
