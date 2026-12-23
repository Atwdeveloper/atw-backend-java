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
import java.util.Objects;
import java.util.UUID;

/**
 * One earning line of a {@link PayrollCredit} (plan §9.5): a Pay Structure component the engine paid, its section,
 * where the money goes (the wallet, or the Benefit's fund) and the amount, kept to 6 decimals like every credit amount
 * (spec §9.1: daily figures to the paisa, rounded once at month end). The component's name is not copied: it lives on
 * the credit's Pay Structure version ({@code pay_structure_component}), which never changes once active. Written once,
 * never edited.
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
}
