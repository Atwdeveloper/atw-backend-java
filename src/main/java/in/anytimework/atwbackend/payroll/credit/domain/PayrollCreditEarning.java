package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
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
 * One earning line of a {@link PayrollCredit} (plan §9.5): a Pay Structure component the engine paid, its section,
 * where the money goes (the wallet, or the Benefit's fund) and the amount, kept to 6 decimals like every credit amount
 * (spec §9.1: daily figures to the paisa, rounded once at month end). The component's name is not copied: it lives on
 * the credit's Pay Structure version ({@code pay_structure_component}), which never changes once active. Written once,
 * never edited.
 *
 * <p>An original credit has {@link EarningLineKind#COMPONENT} lines ({@link #component}), never negative; a correction
 * credit has {@link EarningLineKind#ARREARS} lines ({@link #arrears}), the change on one component, either sign
 * (plan §18 AS); a month-end adjustment credit has one {@link EarningLineKind#MONTH_END_ADJUSTMENT} line
 * ({@link #monthEndAdjustment}), without a component, either sign (step 2b).</p>
 */
@Getter
@Entity
@Table(name = "payroll_credit_earning")
public class PayrollCreditEarning extends BaseEntity {

    @Column(name = "payroll_credit_id", nullable = false, updatable = false)
    private UUID payrollCreditId;

    @Column(name = "pay_component_id", updatable = false)
    private UUID payComponentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "line_kind", nullable = false, updatable = false, length = 30)
    private EarningLineKind lineKind;

    @Enumerated(EnumType.STRING)
    @Column(name = "section", nullable = false, updatable = false, length = 30)
    private PaySection section;

    @Column(name = "inside_pay_rate", nullable = false, updatable = false)
    private boolean insidePayRate;

    @Column(name = "extra_pay_part", nullable = false, updatable = false)
    private boolean extraPayPart;

    @Enumerated(EnumType.STRING)
    @Column(name = "goes_to", nullable = false, updatable = false, length = 20)
    private PayDestination goesTo;

    @Column(name = "amount", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal amount;

    protected PayrollCreditEarning() {
        // required by JPA
    }

    private PayrollCreditEarning(UUID payrollCreditId, UUID payComponentId, EarningLineKind lineKind, PaySection section,
                                 boolean insidePayRate, boolean extraPayPart, PayDestination goesTo, BigDecimal amount) {
        this.payrollCreditId = Objects.requireNonNull(payrollCreditId, "payrollCreditId");
        this.payComponentId = payComponentId;
        this.lineKind = Objects.requireNonNull(lineKind, "lineKind");
        this.section = Objects.requireNonNull(section, "section");
        this.insidePayRate = insidePayRate;
        this.extraPayPart = extraPayPart;
        this.goesTo = Objects.requireNonNull(goesTo, "goesTo");
        this.amount = Objects.requireNonNull(amount, "amount");
    }

    /** A component line, exactly as the engine returned it. */
    public static PayrollCreditEarning component(UUID payrollCreditId, PayResult.Line line) {
        Objects.requireNonNull(line, "line");
        return new PayrollCreditEarning(payrollCreditId, Objects.requireNonNull(line.componentId(), "componentId"),
                EarningLineKind.COMPONENT, line.section(), line.insidePayRate(), line.extraPayPart(), line.goesTo(),
                line.amount());
    }

    /**
     * A correction credit's change on one component ({@link EarningLineKind#ARREARS}; plan §18 AS): what the component
     * should pay on the corrected day minus what is already posted for it, so it may be negative. The section, the
     * place in the pay rate and the destination are the component line's own, so reports total the change with the
     * component. The amount is kept to 6 decimals, like the column, so the line in memory is exactly the line saved.
     *
     * @param payComponentId the component (an arrears line always names one: reports total by component)
     * @param amount         the change, either sign
     * @throws NullPointerException     when a required value is missing (its name is the message)
     * @throws IllegalArgumentException when the change is zero at 6 decimals: a component whose amount doesn't change
     *                                  gets no line
     */
    public static PayrollCreditEarning arrears(UUID payrollCreditId, UUID payComponentId, PaySection section,
                                               boolean insidePayRate, boolean extraPayPart, PayDestination goesTo,
                                               BigDecimal amount) {
        Objects.requireNonNull(payComponentId, "payComponentId");
        BigDecimal change = Objects.requireNonNull(amount, "amount").setScale(6, RoundingMode.HALF_UP);
        if (change.signum() == 0) {
            throw new IllegalArgumentException("An arrears line carries a change, so it can't be zero (component "
                    + payComponentId + ")");
        }
        return new PayrollCreditEarning(payrollCreditId, payComponentId, EarningLineKind.ARREARS, section,
                insidePayRate, extraPayPart, goesTo, change);
    }

    /**
     * A month-end adjustment credit's one line ({@link EarningLineKind#MONTH_END_ADJUSTMENT}; step 2b): the whole
     * adjustment, either sign. It names no component (the Salary month formula adjusts the salary as a whole, not one
     * component of it), sits in the Pay Rate Breakup inside the pay rate, is not extra pay and goes to the wallet, as
     * the database CHECKs require. Kept to 6 decimals, like the column, so the line in memory is exactly the line
     * saved.
     *
     * @param amount the adjustment credit's gross, either sign
     * @throws NullPointerException     when a required value is missing (its name is the message)
     * @throws IllegalArgumentException when the amount is zero at 6 decimals: an adjustment that changes nothing is
     *                                  never posted
     */
    public static PayrollCreditEarning monthEndAdjustment(UUID payrollCreditId, BigDecimal amount) {
        BigDecimal change = Objects.requireNonNull(amount, "amount").setScale(6, RoundingMode.HALF_UP);
        if (change.signum() == 0) {
            throw new IllegalArgumentException("A month-end adjustment line carries a change, so it can't be zero"
                    + " (credit " + payrollCreditId + ")");
        }
        return new PayrollCreditEarning(payrollCreditId, null, EarningLineKind.MONTH_END_ADJUSTMENT,
                PaySection.PAY_RATE_BREAKUP, true, false, PayDestination.WALLET, change);
    }
}
