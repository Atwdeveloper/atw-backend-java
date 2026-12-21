package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One deduction line of a {@link PayrollCredit}: how much of one worker deduction ({@code worker_deduction}) landed on
 * one credit, written with the credit and never worked out again later. {@code amount} is what was actually taken:
 * when the deduction walls (spec §9.1 step 3) cap several deductions, each line is scaled down so a credit's lines
 * always add up to its {@code totalDeductionsApplied}.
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
