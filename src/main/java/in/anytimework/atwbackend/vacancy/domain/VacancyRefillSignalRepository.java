package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * {@code VacancyRefillSignalService} is this module's only caller. No pessimistic locking of its own is
 * needed - every mutating caller into this table ({@code VacancyApplicationService.removeWorker},
 * {@code VacancyAssignmentLookupServiceImpl.endAssignment}, {@code VacancyService.update}'s extension
 * overlap check, and {@code VacancyApplicationService.directAssign}'s close path) already holds the
 * PARENT {@code vacancy} row's pessimistic lock for the whole transaction before ever touching a signal
 * row - same reasoning {@link VacancyApplicationRepository}'s own class Javadoc documents.
 */
public interface VacancyRefillSignalRepository extends JpaRepository<VacancyRefillSignal, UUID> {

    /** The checks-before-insert guard against ever raising a second {@code OPEN} signal for the same vacancy - see {@link VacancyRefillSignal}'s class Javadoc. */
    boolean existsByVacancyIdAndStatus(UUID vacancyId, VacancyRefillSignalStatus status);

    /** The one signal (if any) {@code VacancyApplicationService.directAssign} should close once a replacement is actually assigned. */
    Optional<VacancyRefillSignal> findByVacancyIdAndStatus(UUID vacancyId, VacancyRefillSignalStatus status);

    /** Every {@code OPEN} signal, platform-wide - backs the admin GET endpoint with no company filter applied. */
    Page<VacancyRefillSignal> findByStatus(VacancyRefillSignalStatus status, Pageable pageable);

    /**
     * Every {@code OPEN} signal under one company's own vacancies - an explicit JPQL {@code join ... on}
     * between two unrelated entities (valid since JPA 2.1; {@link VacancyRefillSignal} deliberately holds
     * no JPA relationship to {@link Vacancy}, consistent with every other satellite table in this module),
     * not a cross-module reach: both entities are owned by this SAME module, so joining them here is
     * ordinary intra-module querying - same reasoning {@link VacancyApplicationRepository#findIdsByVacancyCompanyId}
     * already documents for its own identical join.
     */
    @Query("select s from VacancyRefillSignal s join Vacancy v on v.id = s.vacancyId "
            + "where s.status = :status and v.companyId = :companyId")
    Page<VacancyRefillSignal> findByStatusAndVacancyCompanyId(@Param("status") VacancyRefillSignalStatus status,
            @Param("companyId") UUID companyId, Pageable pageable);
}
