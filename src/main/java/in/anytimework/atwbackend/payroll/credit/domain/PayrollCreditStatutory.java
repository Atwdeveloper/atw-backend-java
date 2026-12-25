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
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * One statutory line of a {@link PayrollCredit} (plan §9.5): the statutory row (EPF, EPS, ESIC, Gratuity ...), the
 * rate row it used ({@code statutory_component_rate}, which also names the law version), who pays it, the base and
 * the amount. A ₹0 line is kept with its note (capped at the ceiling, or moved at an age) so the pay slip can say why.
 * Names, rates and report fields are read from the rate row, which never changes once in force. Written once.
 *
 * <p><b>Two kinds</b> ({@link StatutoryLineKind}; plan §18 AS). An original credit's lines are
 * {@link StatutoryLineKind#CALCULATED}: the engine worked them out, and they are never negative. A correction credit's
 * lines are {@link StatutoryLineKind#CORRECTION}: the change on one row, either sign, using the same rate row as the
 * line it corrects.</p>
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

    /** Worked out by the engine, or a correction's change (see the class Javadoc). */
    @Enumerated(EnumType.STRING)
    @Column(name = "line_kind", nullable = false, updatable = false, length = 20)
    private StatutoryLineKind lineKind;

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

    /** A line the engine worked out for an original credit ({@link StatutoryLineKind#CALCULATED}), as returned. */
    public PayrollCreditStatutory(UUID payrollCreditId, UUID statutoryComponentId, UUID statutoryComponentRateId,
                                  PaidBy paidBy, BigDecimal baseAmount, BigDecimal amount, String note) {
        this(payrollCreditId, statutoryComponentId, statutoryComponentRateId, StatutoryLineKind.CALCULATED, paidBy,
                baseAmount, amount, note);
    }

    private PayrollCreditStatutory(UUID payrollCreditId, UUID statutoryComponentId, UUID statutoryComponentRateId,
                                   StatutoryLineKind lineKind, PaidBy paidBy, BigDecimal baseAmount, BigDecimal amount,
                                   String note) {
        this.payrollCreditId = Objects.requireNonNull(payrollCreditId, "payrollCreditId");
        this.statutoryComponentId = Objects.requireNonNull(statutoryComponentId, "statutoryComponentId");
        this.statutoryComponentRateId = Objects.requireNonNull(statutoryComponentRateId, "statutoryComponentRateId");
        this.lineKind = Objects.requireNonNull(lineKind, "lineKind");
        this.paidBy = Objects.requireNonNull(paidBy, "paidBy");
        this.baseAmount = Objects.requireNonNull(baseAmount, "baseAmount");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.note = note;
    }

    /**
     * A correction credit's change on one statutory row ({@link StatutoryLineKind#CORRECTION}; plan §18 AS): the base
     * and the amount the row should have minus what is already posted for it, so either may be negative. The rate row
     * is the one the corrected line used (a correction never changes the law a day was paid under). Both values are
     * kept to 6 decimals, like the columns, so the line in memory is exactly the line saved.
     *
     * @param note why part of the change was not deducted (a monthly wage ceiling cut it), or {@code null}
     * @throws NullPointerException when a required value is missing (its name is the message)
     */
    public static PayrollCreditStatutory correction(UUID payrollCreditId, UUID statutoryComponentId,
                                                    UUID statutoryComponentRateId, PaidBy paidBy, BigDecimal baseAmount,
                                                    BigDecimal amount, String note) {
        return new PayrollCreditStatutory(payrollCreditId, statutoryComponentId, statutoryComponentRateId,
                StatutoryLineKind.CORRECTION, paidBy, toColumnScale(baseAmount), toColumnScale(amount), note);
    }

    /**
     * The value at 6 decimals, the column scale (HALF_UP rounds a tie away from zero, as PostgreSQL does), or
     * {@code null} for {@code null}: the constructor then names the missing value.
     */
    private static BigDecimal toColumnScale(BigDecimal value) {
        return value == null ? null : value.setScale(6, RoundingMode.HALF_UP);
    }
}
