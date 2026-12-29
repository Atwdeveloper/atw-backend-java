package in.anytimework.atwbackend.payroll.monthend.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** The rows of the frozen months (step 2c). */
public interface PayrollWorkerMonthLineRepository extends JpaRepository<PayrollWorkerMonthLine, UUID> {

    /** The rows of these frozen months, in their display order (uses {@code idx_payroll_worker_month_line_month}). */
    List<PayrollWorkerMonthLine> findByPayrollWorkerMonthIdInOrderByDisplayOrderAsc(Collection<UUID> workerMonthIds);
}
