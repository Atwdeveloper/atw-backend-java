package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One statutory line of a {@link PayrollCredit} (plan §9.5): the statutory row (EPF, EPS, ESIC, Gratuity ...), the
 * rate row it used ({@code statutory_component_rate}, which also names the law version), who pays it, the base and
 * the amount. A ₹0 line is kept with its note (capped at the ceiling, or moved at an age) so the pay slip can say why.
 * Names, rates and report fields are read from the rate row, which never changes once in force. Written once.
 */
@Getter
@Entity
@Table(name = "payroll_credit_statutory")
public class PayrollCreditStatutory extends BaseEntity {

    @Column(name = "payroll_credit_id", nullable = false, updatable = false)
    private UUID payrollCreditId;

    @Column(name = "statutory_component_id", nullable = false, updatable = false)
    private UUID statutoryComponentId;

    @Column(name = "statutory_component_rate_id", nullable = false, updatable = false)
    private UUID statutoryComponentRateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "paid_by", nullable = false, updatable = false, length = 20)
    private PaidBy paidBy;

    @Column(name = "base_amount", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal baseAmount;

    @Column(name = "amount", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal amount;

    @Column(name = "note", updatable = false, length = 300)
    private String note;

    protected PayrollCreditStatutory() {
        // required by JPA
    }

    public PayrollCreditStatutory(UUID payrollCreditId, UUID statutoryComponentId, UUID statutoryComponentRateId,
                                  PaidBy paidBy, BigDecimal baseAmount, BigDecimal amount, String note) {
        this.payrollCreditId = Objects.requireNonNull(payrollCreditId, "payrollCreditId");
        this.statutoryComponentId = Objects.requireNonNull(statutoryComponentId, "statutoryComponentId");
        this.statutoryComponentRateId = Objects.requireNonNull(statutoryComponentRateId, "statutoryComponentRateId");
        this.paidBy = Objects.requireNonNull(paidBy, "paidBy");
        this.baseAmount = Objects.requireNonNull(baseAmount, "baseAmount");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.note = note;
    }
}
