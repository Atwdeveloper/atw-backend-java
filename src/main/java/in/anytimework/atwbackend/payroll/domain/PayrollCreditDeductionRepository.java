package in.anytimework.atwbackend.payroll.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayrollCreditDeductionRepository extends JpaRepository<PayrollCreditDeduction, UUID> {

    /** Every breakdown line for one credit - the single-credit admin detail view. */
    List<PayrollCreditDeduction> findByPayrollCreditId(UUID payrollCreditId);

    /** Every breakdown line across a batch of credits - the earning calendar's one-month-at-a-time read, one query instead of one per day. */
    List<PayrollCreditDeduction> findByPayrollCreditIdIn(Collection<UUID> payrollCreditIds);
}
