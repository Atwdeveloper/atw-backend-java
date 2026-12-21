package in.anytimework.atwbackend.payroll.statutory.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface StatutoryEligibilityDecisionRepository extends JpaRepository<StatutoryEligibilityDecision, UUID> {

    /**
     * Saves the decision for the period unless one exists. Two credits racing here both succeed: the second insert does
     * nothing, and both then read the same row, so a period is decided exactly once. The basis amount stays empty
     * until the CA confirms which wage decides eligibility (plan §17 item 3).
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO statutory_eligibility (id, worker_id, statutory_category_id, period_start, period_end, "
            + "eligible, decided_on, created_at, updated_at, created_by, version) "
            + "VALUES (gen_random_uuid(), :workerId, :categoryId, :periodStart, :periodEnd, :eligible, :decidedOn, "
            + "now(), now(), 'system', 0) "
            + "ON CONFLICT (worker_id, statutory_category_id, period_start) DO NOTHING", nativeQuery = true)
    int insertIfMissing(@Param("workerId") UUID workerId, @Param("categoryId") UUID categoryId,
                        @Param("periodStart") LocalDate periodStart, @Param("periodEnd") LocalDate periodEnd,
                        @Param("eligible") boolean eligible, @Param("decidedOn") LocalDate decidedOn);

    Optional<StatutoryEligibilityDecision> findByWorkerIdAndStatutoryCategoryIdAndPeriodStart(UUID workerId,
                                                                                            UUID statutoryCategoryId,
                                                                                            LocalDate periodStart);
}
