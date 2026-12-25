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
 * <p><b>Three kinds</b> ({@link StatutoryLineKind}; plan §18 AS). An original credit's lines are
 * {@link StatutoryLineKind#CALCULATED}: the engine worked them out, and they are never negative. A correction credit's
 * lines are {@link StatutoryLineKind#CORRECTION}: the change on one row, either sign, using the same rate row as the
 * line it corrects. An arrears correction's lines (step 2a-3, a late government notice, plan §18 AS-22) are
 * {@link StatutoryLineKind#ARREARS}: the amount the notice's rate change adds on one row, with a base of 0 and the rate
 * row of the notice's version.</p>
 */
@Getter
@Entity
@Table(name = "payroll_credit_statutory")
public class PayrollCreditStatutory extends BaseEntity {

    /** The longest note the column holds (VARCHAR(300)). */
    static final int NOTE_MAX_LENGTH = 300;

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

    @Column(name = "note", updatable = false, length = NOTE_MAX_LENGTH)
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
     * is the one of the law the day was last priced under (a correction never changes that law): the original's, or,
     * once a late notice's arrears were posted for the day, the notice's (plan §18 AS-29, AT-7). Both values are kept
     * to 6 decimals, like the columns, so the line in memory is exactly the line saved.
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
     * An arrears correction's change on one statutory row after a late government notice changed its rate
     * ({@link StatutoryLineKind#ARREARS}; plan §18 AS-22, AT-3): the base is always 0 (arrears pay no new wages, so the
     * ECR / ESIC wages and the running totals' bases don't change; a CHECK holds it), and the amount is what the rate
     * change adds on the base the day already used: below zero when the rate went down (a refund). The rate row is the
     * one of the notice's version, the law the day is now priced under. The amount is kept to 6 decimals, like the
     * column, so the line in memory is exactly the line saved.
     *
     * @param amount the arrears, either sign (a monthly wage ceiling may already have cut an increase)
     * @param note   the working, e.g. "Arrears: ₹10,000.00 × (1.00% − 0.75%), late government notice of 20-May-2026",
     *               with the ceiling's note appended when one cut it; cut to the column's {@value #NOTE_MAX_LENGTH}
     *               characters (the last one "…") if longer
     * @throws NullPointerException when a required value is missing (its name is the message)
     */
    public static PayrollCreditStatutory arrears(UUID payrollCreditId, UUID statutoryComponentId,
                                                 UUID statutoryComponentRateId, PaidBy paidBy, BigDecimal amount,
                                                 String note) {
        return new PayrollCreditStatutory(payrollCreditId, statutoryComponentId, statutoryComponentRateId,
                StatutoryLineKind.ARREARS, paidBy, BigDecimal.ZERO.setScale(6), toColumnScale(amount),
                fitNote(note));
    }

    /** The note as the column keeps it: whole when it fits, else cut to {@value #NOTE_MAX_LENGTH} characters. */
    private static String fitNote(String note) {
        if (note == null || note.length() <= NOTE_MAX_LENGTH) {
            return note;
        }
        return note.substring(0, NOTE_MAX_LENGTH - 1) + "…";
    }

    /**
     * The value at 6 decimals, the column scale (HALF_UP rounds a tie away from zero, as PostgreSQL does), or
     * {@code null} for {@code null}: the constructor then names the missing value.
     */
    private static BigDecimal toColumnScale(BigDecimal value) {
        return value == null ? null : value.setScale(6, RoundingMode.HALF_UP);
    }
}
