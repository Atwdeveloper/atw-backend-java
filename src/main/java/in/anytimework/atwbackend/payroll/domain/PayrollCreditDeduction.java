package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One line of a {@link PayrollCredit}'s own {@code totalDeductionsApplied} breakdown: exactly how much of
 * ONE {@link WorkerDeduction} actually landed on ONE credit - the authoritative, point-in-time snapshot
 * {@code payroll.application.PayrollCreditService} writes alongside the credit itself, at computation time,
 * never re-derived later. {@link #amount} is the ACTUAL rupee amount this deduction contributed to THIS
 * credit, never the deduction's own nominal {@code amount} - when the minimum-wage/50%-of-wages wall (Sec
 * 9.1 step 3) proportionally caps several simultaneous deductions, each line is scaled down so the full set
 * for one credit always sums exactly to that credit's own {@code totalDeductionsApplied} (see {@code
 * PayrollCreditService}'s own Javadoc for the allocation formula).
 *
 * <p>{@link #payrollCreditId}/{@link #workerDeductionId} are plain UUID columns, no JPA relationship - the
 * same convention {@link PayrollAnomaly#getPayrollCreditId()} already established for a same-module,
 * cross-aggregate reference.</p>
 */
@Getter
@Entity
@Table(name = "payroll_credit_deduction")
public class PayrollCreditDeduction extends BaseEntity {

    @Column(name = "payroll_credit_id", nullable = false)
    private UUID payrollCreditId;

    @Column(name = "worker_deduction_id", nullable = false)
    private UUID workerDeductionId;

    @Column(name = "amount", nullable = false, precision = 14, scale = 6)
    private BigDecimal amount;

    protected PayrollCreditDeduction() {
        // required by JPA
    }

    public PayrollCreditDeduction(UUID payrollCreditId, UUID workerDeductionId, BigDecimal amount) {
        this.payrollCreditId = payrollCreditId;
        this.workerDeductionId = workerDeductionId;
        this.amount = amount;
    }
}
