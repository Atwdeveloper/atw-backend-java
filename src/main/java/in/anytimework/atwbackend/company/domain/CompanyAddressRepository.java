package in.anytimework.atwbackend.company.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CompanyAddressRepository extends JpaRepository<CompanyAddress, UUID> {

    List<CompanyAddress> findByCompanyId(UUID companyId);

    /** Every address row for the given companies, in one query - for a future batch-resolved list/export page, mirroring worker.domain.WorkerAddressRepository.findByWorkerIdIn. */
    List<CompanyAddress> findByCompanyIdIn(Collection<UUID> companyIds);

    Optional<CompanyAddress> findByCompanyIdAndPrimaryTrue(UUID companyId);

    /** Pure ownership check (ignores the address's own nullable {@code stateId}) - backs {@code CompanyLookupService.addressBelongsToCompany}. */
    boolean existsByIdAndCompanyId(UUID id, UUID companyId);

    /** The earliest-created surviving address for a company - used by {@code CompanyAddressService.delete} to auto-promote a replacement primary when the current primary is soft-deleted. */
    Optional<CompanyAddress> findFirstByCompanyIdOrderByCreatedAtAsc(UUID companyId);

    /**
     * The state of each of these addresses, as plain values, for the ones that exist (not soft-deleted) and have a
     * state - backs {@code CompanyLookupService.addressStateIds} (payroll matches a minimum wage change to the running
     * vacancies of its state, payroll redesign step 2d). The caller keeps each IN list to at most 1,000 ids.
     */
    @Query("select a.id as id, a.address.stateId as stateId from CompanyAddress a "
            + "where a.id in :ids and a.deletedAt is null and a.address.stateId is not null")
    List<AddressStateRow> findStateIdsByIdIn(@Param("ids") Collection<UUID> ids);

    /** One row of {@link #findStateIdsByIdIn}. */
    interface AddressStateRow {
        UUID getId();

        UUID getStateId();
    }
}
