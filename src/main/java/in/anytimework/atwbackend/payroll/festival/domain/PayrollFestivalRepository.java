package in.anytimework.atwbackend.payroll.festival.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The company festivals ({@code payroll_festival}, V97; payroll redesign step 2f). */
public interface PayrollFestivalRepository extends JpaRepository<PayrollFestival, UUID>,
        JpaSpecificationExecutor<PayrollFestival> {

    /**
     * A company's active festivals from {@code from} to {@code to} (both included), by date then by when they were added.
     * Their sites and vacancies load in batches. Backed by {@code idx_payroll_festival_company_date}.
     */
    @Query("select f from PayrollFestival f where f.companyId = :companyId "
            + "and f.status = in.anytimework.atwbackend.payroll.festival.domain.FestivalStatus.ACTIVE "
            + "and f.festivalDate >= :from and f.festivalDate <= :to order by f.festivalDate asc, f.createdAt asc")
    List<PayrollFestival> findActiveBetween(@Param("companyId") UUID companyId, @Param("from") LocalDate from,
                                            @Param("to") LocalDate to);

    /** One festival, locked for update until the transaction ends (a change or a delete). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from PayrollFestival f where f.id = :id")
    Optional<PayrollFestival> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Serialises the festival writes of one company until the transaction ends ({@code pg_advisory_xact_lock} on a key
     * made from the company id): the check that no vacancy is covered twice on one date reads the company's other
     * festivals, so two saves at the same moment must not both pass it.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(hashtextextended(CAST(:companyId AS text) || ':payroll_festival', 0))",
            nativeQuery = true)
    void lockCompanyCalendar(@Param("companyId") UUID companyId);
}
