package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;

/**
 * A named partner commission plan: the share of ATW's service fee a partner earns for the companies they
 * hold ({@link #companySharePercent}) and for the workers they sourced ({@link #workerSharePercent}),
 * optionally capped per company per month (spec section 12.3 / 12.7).
 *
 * <p><b>The commercial terms are immutable</b> - there is deliberately no setter for the two percentages
 * or the cap, the same "a change is always a new row" philosophy as the old {@code payroll.domain.PayrollRate}
 * (dropped by V70; today's Payroll Settings keep it).
 * Changing terms means creating a new rule and making it the default and/or assigning it to partners from
 * a future date, so this row doubles as its own snapshot: a commission computed with it can always be
 * re-explained later. Only the labels ({@link #updateDetails}) and the lifecycle flags (default, status)
 * change.</p>
 *
 * <p>Exactly one rule is the default at any time (DB-enforced by {@code uq_partner_commission_rule_default},
 * same partial-unique-index mechanism as {@code company.domain.CompanyAddress#isPrimary()}), and the
 * default must always be {@code ACTIVE} ({@code chk_partner_commission_rule_default_active}). The mutators
 * below are deliberately dumb; {@code PartnerCommissionRuleService} enforces those rules before calling
 * them and the database is the final backstop.</p>
 */
@Getter
@Entity
@Table(name = "partner_commission_rule")
public class PartnerCommissionRule extends BaseEntity {

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "company_share_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal companySharePercent;

    @Column(name = "worker_share_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal workerSharePercent;

    /** Rupees per company per month; {@code null} means no cap. */
    @Column(name = "monthly_cap_per_company", precision = 12, scale = 2)
    private BigDecimal monthlyCapPerCompany;

    /** Mapped to {@code is_default}; named {@code defaultRule} because {@code default} is a Java keyword. */
    @Column(name = "is_default", nullable = false)
    private boolean defaultRule;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected PartnerCommissionRule() {
        // required by JPA
    }

    /** A new rule always starts ACTIVE and NOT the default - becoming the default is a separate, explicit action. */
    public PartnerCommissionRule(String name, String description, BigDecimal companySharePercent,
                                 BigDecimal workerSharePercent, BigDecimal monthlyCapPerCompany) {
        this.name = name;
        this.description = description;
        this.companySharePercent = companySharePercent;
        this.workerSharePercent = workerSharePercent;
        this.monthlyCapPerCompany = monthlyCapPerCompany;
        this.defaultRule = false;
        this.status = ActiveStatus.ACTIVE;
    }

    /** Labels only - the commercial terms can never be edited (see class Javadoc). */
    public void updateDetails(String name, String description) {
        this.name = name;
        this.description = description;
    }

    public void markAsDefault() {
        this.defaultRule = true;
    }

    public void clearDefault() {
        this.defaultRule = false;
    }

    public void activate() {
        this.status = ActiveStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = ActiveStatus.INACTIVE;
    }
}
