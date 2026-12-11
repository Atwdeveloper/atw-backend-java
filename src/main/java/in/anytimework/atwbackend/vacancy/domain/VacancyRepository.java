package in.anytimework.atwbackend.vacancy.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface VacancyRepository extends JpaRepository<Vacancy, UUID>, JpaSpecificationExecutor<Vacancy> {

    /**
     * Locks the row for update before re-validating the field-locking tiers against fresh state -
     * every mutating service method (update, publish) must read through this, not plain
     * {@code findById}, so two concurrent updates (or an update racing a publish) can never both
     * validate against the same stale snapshot. Same pattern as
     * {@code DesignationRepository#findByIdForUpdate}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Vacancy v where v.id = :id")
    Optional<Vacancy> findByIdForUpdate(@Param("id") UUID id);

    /** Atomic, gap-tolerant source for the human-facing vacancy_code - see CompanyService.generateCompanyCode's identical pattern. */
    @Query(value = "SELECT nextval('vacancy_code_seq')", nativeQuery = true)
    long nextVacancyCodeSequenceValue();
}
