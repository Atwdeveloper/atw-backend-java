package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayrollRateRepository extends JpaRepository<PayrollRate, UUID>, JpaSpecificationExecutor<PayrollRate> {

    /** Matches the partial unique index (ACTIVE rows only) - see V49's migration comment. */
    boolean existsByRateTypeAndEffectiveFromAndStatus(PayrollRateType rateType, LocalDate effectiveFrom, ActiveStatus status);

    /**
     * The applicable version as of a date: the latest active row whose effective_from has arrived. Used
     * by {@code PayrollRateLookupServiceImpl} - the standard "latest ACTIVE row at or before this date"
     * resolution this codebase uses for every effective-dated, {@code rateType}-enum-keyed table.
     */
    Optional<PayrollRate> findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            PayrollRateType rateType, ActiveStatus status, LocalDate effectiveFrom);

    /**
     * The next scheduled change after a date: the earliest active row whose effective_from is still ahead. The Pay
     * Structure form rules show it next to each legal limit ("from 01-Apr-2027: 2.5") so an admin preparing a draft
     * sees a change that is already announced. Returns {@code Optional} so a reader never has to catch anything.
     */
    Optional<PayrollRate> findFirstByRateTypeAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
            PayrollRateType rateType, ActiveStatus status, LocalDate effectiveFrom);

    /**
     * The id of the single current row for EVERY rate type at once - backs the admin "current rate per
     * type" listing, as opposed to
     * {@link #findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc}'s
     * single-type resolution. {@code DISTINCT ON} has no JPQL/HQL equivalent, hence native - the same
     * "current row per key" native-query shape this codebase uses for every such repository.
     */
    @Query(value = """
            SELECT DISTINCT ON (rate_type) id
            FROM payroll_rate
            WHERE status = 'ACTIVE' AND effective_from <= :asOf
            ORDER BY rate_type, effective_from DESC
            """, nativeQuery = true)
    List<UUID> findCurrentRateIds(@Param("asOf") LocalDate asOf);
}
