package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A date-effective statutory/payroll numeric constant (see {@link PayrollRateType} for the full list -
 * PF/ESIC/gratuity/bonus/GST percentages, wage ceilings, and the plain-count constants payroll/attendance
 * formulas need), effective from a given date. Modeled byte-for-byte on {@code MinimumWageRate}'s
 * established pattern - deliberately immutable once created: {@code rateType}/{@code rateValue}/
 * {@code effectiveFrom} have no setters, by design. A rate correction is always a NEW row with its own
 * {@code effectiveFrom}, never an edit of an existing one, so a past payroll run that already used the old
 * rate remains reproducible. The only mutation allowed is {@link #activate()}/{@link #deactivate()}, for
 * retracting a row entered in error.
 *
 * <p>{@code rateValue} is a single generous {@code NUMERIC(14,4)} column, not separate
 * percent/amount/count columns - deliberately, since {@link PayrollRateType} mixes percentages (e.g.
 * {@code EMPLOYER_EPF_PERCENT} = 3.67), rupee amounts (e.g. {@code PF_WAGE_CEILING} = 15000.0000), and
 * plain counts (e.g. {@code STANDARD_MONTH_DAYS} = 26) under one concept: "the current numeric value of
 * this named payroll constant, as of a date". {@code rateType} alone tells a caller which interpretation
 * applies - splitting storage by interpretation would only duplicate the same effective-dating/versioning
 * machinery three times over.</p>
 */
@Getter
@Entity
@Table(name = "payroll_rate")
public class PayrollRate extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "rate_type", nullable = false, length = 40)
    private PayrollRateType rateType;

    @Column(name = "rate_value", nullable = false, precision = 14, scale = 4)
    private BigDecimal rateValue;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected PayrollRate() {
        // required by JPA
    }

    public PayrollRate(PayrollRateType rateType, BigDecimal rateValue, LocalDate effectiveFrom) {
        this.rateType = rateType;
        this.rateValue = rateValue;
        this.effectiveFrom = effectiveFrom;
        this.status = ActiveStatus.ACTIVE;
    }

    public void activate() {
        this.status = ActiveStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = ActiveStatus.INACTIVE;
    }
}
