package in.anytimework.atwbackend.company.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface CompanyUserRepository extends JpaRepository<CompanyUser, UUID> {

    /** Only ever true for a non-deleted company user - {@link CompanyUser}'s {@code @SQLRestriction} applies here too. */
    boolean existsByEmailIgnoreCase(String email);

    List<CompanyUser> findByCompanyId(UUID companyId);

    /** Id-only projection (no entity loaded into the persistence context) - used by CompanyService's status-change cascade right before a bulk update on this same table/company_refresh_token, so a stale managed entity is never read back afterward in the same transaction. */
    @Query("select u.id from CompanyUser u where u.companyId = :companyId")
    List<UUID> findIdsByCompanyId(@Param("companyId") UUID companyId);

    /**
     * Sets every one of this company's users to {@code status} in one statement - the cascade
     * {@code CompanyService} fires on a company status change into/out of ACTIVE (see
     * {@link Company}'s Javadoc). Guarded by {@code status <> :status} so a no-op case touches no
     * rows. Same bulk-JPQL-update convention as {@code identity.domain.AdminRefreshTokenRepository.revokeAllActiveForAdmin}.
     */
    @Modifying
    @Query("update CompanyUser u set u.status = :status where u.companyId = :companyId and u.status <> :status")
    int updateStatusForCompany(@Param("companyId") UUID companyId, @Param("status") CompanyUserStatus status);

    /**
     * The OWNER login of each of these companies, with the company's name, as plain values - only an ACTIVE company
     * and an ACTIVE owner, neither soft-deleted. A company has one owner today; should it ever have more, its rows come
     * oldest first, so the caller keeps the first. Backs {@code CompanyLookupService.noticeContacts} (payroll's change
     * notices email each affected company's owner, payroll redesign step 2d). {@code deletedAt} is checked here in so
     * many words, not left to the entities' {@code @SQLRestriction}, because {@link Company} is reached through an
     * explicit join. The caller keeps each IN list to at most 1,000 ids.
     */
    @Query("select c.id as companyId, c.name as companyName, u.name as ownerName, u.email as ownerEmail "
            + "from CompanyUser u join Company c on c.id = u.companyId "
            + "where u.companyId in :companyIds "
            + "and c.status = in.anytimework.atwbackend.company.domain.CompanyStatus.ACTIVE and c.deletedAt is null "
            + "and u.role = in.anytimework.atwbackend.company.domain.CompanyUserRole.OWNER "
            + "and u.status = in.anytimework.atwbackend.company.domain.CompanyUserStatus.ACTIVE "
            + "and u.deletedAt is null "
            + "order by u.companyId asc, u.createdAt asc, u.id asc")
    List<OwnerContactRow> findActiveOwnerContacts(@Param("companyIds") Collection<UUID> companyIds);

    /** One row of {@link #findActiveOwnerContacts}. */
    interface OwnerContactRow {
        UUID getCompanyId();

        String getCompanyName();

        String getOwnerName();

        String getOwnerEmail();
    }
}
