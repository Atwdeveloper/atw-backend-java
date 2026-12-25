package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayrollCreditDeductionRepository extends JpaRepository<PayrollCreditDeduction, UUID> {

    /**
     * Every breakdown line across a batch of credits - the earning calendar's one-month-at-a-time read (one
     * query instead of one per day), and the single-credit admin detail view (a one-element batch).
     */
    List<PayrollCreditDeduction> findByPayrollCreditIdIn(Collection<UUID> payrollCreditIds);

    /**
     * Whether a deduction already has a line on a credit dated {@code creditDate} (a recurring one is charged once a
     * day). A FORFEITED credit doesn't count: it is never paid, so a later credit that day may still take the charge
     * (step 1f review). A same-day credit saved before the forfeit isn't charged again (rare: two assignments at one
     * company on the same day). A correction credit never takes a deduction (plan §18 AS), so it adds no line here.
     */
    @Query("select count(l) > 0 from PayrollCreditDeduction l, PayrollCredit c "
            + "where l.payrollCreditId = c.id and l.workerDeductionId = :deductionId and c.creditDate = :creditDate "
            + "and c.status <> in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.FORFEITED")
    boolean existsRecurringOn(@Param("deductionId") UUID deductionId, @Param("creditDate") LocalDate creditDate);
}
