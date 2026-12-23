package in.anytimework.atwbackend.payroll.statutory.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A worker's eligibility for a statutory category that has a wage limit (ESIC), decided once for a whole period and
 * kept for it (spec p.9: "once covered, ESIC continues to the end of the contribution period"). Created on the first
 * credit in the period ({@link StatutoryEligibilityDecisionRepository#insertIfMissing}), never edited.
 *
 * <p>{@code basisAmount} is the wage that decided it. It stays empty, and every worker is eligible, until the CA
 * confirms which wage decides ESIC eligibility (plan §17 item 3).</p>
 */
@Getter
@Entity
@Table(name = "statutory_eligibility")
public class StatutoryEligibilityDecision extends BaseEntity {

    @Column(name = "worker_id", nullable = false, updatable = false)
    private UUID workerId;

    @Column(name = "statutory_category_id", nullable = false, updatable = false)
    private UUID statutoryCategoryId;

    @Column(name = "period_start", nullable = false, updatable = false)
    private LocalDate periodStart;

    @Column(name = "period_end", nullable = false, updatable = false)
    private LocalDate periodEnd;

    @Column(name = "eligible", nullable = false, updatable = false)
    private boolean eligible;

    @Column(name = "decided_on", nullable = false, updatable = false)
    private LocalDate decidedOn;

    @Column(name = "basis_amount", updatable = false, precision = 14, scale = 6)
    private BigDecimal basisAmount;

    protected StatutoryEligibilityDecision() {
        // required by JPA
    }

    /**
     * Whether this is the interim decision made before the CA confirmed which wage decides eligibility (plan §17 item
     * 3): no basis amount. Once that rule exists, provisional decisions are to be decided again, not kept.
     */
    public boolean isProvisional() {
        return basisAmount == null;
    }
}
