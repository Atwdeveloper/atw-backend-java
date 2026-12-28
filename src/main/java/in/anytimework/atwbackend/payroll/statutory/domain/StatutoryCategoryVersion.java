package in.anytimework.atwbackend.payroll.statutory.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A statutory category's rules from a date (plan §4.2 "Change from a date", §9.1). Together with its
 * {@link StatutoryComponentRate} rows it is a FULL snapshot of the category from {@code effectiveFrom} until the
 * next live version's date. Never edited: a change is always a new version. Only a future version can be
 * cancelled, via {@link #cancel()}.
 */
@Getter
@Entity
@Table(name = "statutory_category_version")
public class StatutoryCategoryVersion extends BaseEntity {

    @Column(name = "statutory_category_id", nullable = false, updatable = false)
    private UUID statutoryCategoryId;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    /** {@code false} = "the whole category is inactive from this date": nothing in it is charged. */
    @Column(name = "category_active", nullable = false, updatable = false)
    private boolean categoryActive;

    @Enumerated(EnumType.STRING)
    @Column(name = "eligibility_rule", nullable = false, updatable = false, length = 20)
    private EligibilityRule eligibilityRule;

    /** Set exactly when {@link #eligibilityRule} is {@link EligibilityRule#WAGE_LIMIT}. */
    @Column(name = "wage_limit", updatable = false, precision = 12, scale = 2)
    private BigDecimal wageLimit;

    @Enumerated(EnumType.STRING)
    @Column(name = "eligibility_period", nullable = false, updatable = false, length = 20)
    private EligibilityPeriod eligibilityPeriod;

    @Column(name = "apply_fifty_percent_rule", nullable = false, updatable = false)
    private boolean applyFiftyPercentRule;

    /**
     * A late government notice: a back-dated version (Super Admin, reason mandatory). When it only changes rates,
     * payroll posts arrears for credits already made (step 2a-3); anything else is settled by hand.
     */
    @Column(name = "late_notice", nullable = false, updatable = false)
    private boolean lateNotice;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private StatutoryVersionStatus status;

    protected StatutoryCategoryVersion() {
        // required by JPA
    }

    public StatutoryCategoryVersion(UUID statutoryCategoryId, LocalDate effectiveFrom, boolean categoryActive,
                                    EligibilityRule eligibilityRule, BigDecimal wageLimit,
                                    EligibilityPeriod eligibilityPeriod, boolean applyFiftyPercentRule,
                                    boolean lateNotice, String reason) {
        this.statutoryCategoryId = statutoryCategoryId;
        this.effectiveFrom = effectiveFrom;
        this.categoryActive = categoryActive;
        this.eligibilityRule = eligibilityRule;
        this.wageLimit = wageLimit;
        this.eligibilityPeriod = eligibilityPeriod;
        this.applyFiftyPercentRule = applyFiftyPercentRule;
        this.lateNotice = lateNotice;
        this.reason = reason;
        this.status = StatutoryVersionStatus.ACTIVE;
    }

    /** Cancels this (future) version. The caller checks that its date is still ahead. */
    public void cancel() {
        this.status = StatutoryVersionStatus.CANCELLED;
    }

    public boolean isLive() {
        return status == StatutoryVersionStatus.ACTIVE;
    }
}
