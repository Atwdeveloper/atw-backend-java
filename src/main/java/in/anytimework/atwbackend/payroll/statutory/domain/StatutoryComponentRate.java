package in.anytimework.atwbackend.payroll.statutory.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One row's settings inside one {@link StatutoryCategoryVersion} (plan §9.1). Immutable once saved: a change is a
 * new version with new rate rows. A credit stores the rate row it used, so its payslip and government file always
 * show the name and paid-by of that date.
 */
@Getter
@Entity
@Table(name = "statutory_component_rate")
public class StatutoryComponentRate extends BaseEntity {

    @Column(name = "statutory_category_version_id", nullable = false, updatable = false)
    private UUID statutoryCategoryVersionId;

    @Column(name = "statutory_component_id", nullable = false, updatable = false)
    private UUID statutoryComponentId;

    @Column(name = "name", nullable = false, updatable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "paid_by", nullable = false, updatable = false, length = 20)
    private PaidBy paidBy;

    /** Where the amount goes in the ECR / ESIC file ("Not in any file" if none). */
    @Column(name = "report_field", nullable = false, updatable = false, length = 100)
    private String reportField;

    /** {@code false} = this row is switched off from this version's date; earlier credits keep it. */
    @Column(name = "active", nullable = false, updatable = false)
    private boolean active;

    @Column(name = "rate_percent", nullable = false, updatable = false, precision = 7, scale = 4)
    private BigDecimal ratePercent;

    /** Monthly wage ceiling the rate applies to (e.g. Rs 15,000 for Employee PF), or {@code null} for none. */
    @Column(name = "wage_ceiling", updatable = false, precision = 12, scale = 2)
    private BigDecimal wageCeiling;

    /** Age rule: from this age the row stops and its amount moves to {@link #moveToComponentId}. */
    @Column(name = "stop_at_age", updatable = false)
    private Integer stopAtAge;

    @Column(name = "move_to_component_id", updatable = false)
    private UUID moveToComponentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "rounding", nullable = false, updatable = false, length = 20)
    private StatutoryRounding rounding;

    protected StatutoryComponentRate() {
        // required by JPA
    }

    public StatutoryComponentRate(UUID statutoryCategoryVersionId, UUID statutoryComponentId, String name,
                                  PaidBy paidBy, String reportField, boolean active, BigDecimal ratePercent,
                                  BigDecimal wageCeiling, Integer stopAtAge, UUID moveToComponentId,
                                  StatutoryRounding rounding) {
        this.statutoryCategoryVersionId = statutoryCategoryVersionId;
        this.statutoryComponentId = statutoryComponentId;
        this.name = name;
        this.paidBy = paidBy;
        this.reportField = reportField;
        this.active = active;
        this.ratePercent = ratePercent;
        this.wageCeiling = wageCeiling;
        this.stopAtAge = stopAtAge;
        this.moveToComponentId = moveToComponentId;
        this.rounding = rounding;
    }
}
