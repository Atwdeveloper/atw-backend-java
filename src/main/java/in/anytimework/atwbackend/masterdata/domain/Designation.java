package in.anytimework.atwbackend.masterdata.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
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
 * A job title/role (e.g. Helper, Supervisor) that a vacancy is posted under and a worker is hired
 * for. Its industry assignment (including which one is PRIMARY) lives on the separate
 * {@link DesignationIndustry} entity/repository, not a field here - converted from a plain
 * {@code @ManyToMany}/{@code @JoinTable} once the relationship needed to carry that extra
 * {@code isPrimary} business column (see {@code DesignationIndustry}'s own Javadoc).
 *
 * <p>{@code skillCategoryId} is optional and exists purely to resolve the applicable
 * {@link MinimumWageRate} (state x skill category) for this designation - plain UUID, not a JPA
 * relationship, same reasoning as {@link Skill#getDesignationId()}.</p>
 */
@Getter
@Entity
@Table(name = "designation")
public class Designation extends BaseEntity {

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    /** Optional icon, stored by the document module - see MasterDataImageSupport. */
    @Column(name = "image_document_id")
    private UUID imageDocumentId;

    @Column(name = "skill_category_id")
    private UUID skillCategoryId;

    /**
     * Employer statutory-contribution opt-outs for this designation - Super-Admin-only (see
     * {@code AdminDesignationController}'s {@code statutory-settings} endpoint), since turning these
     * off changes the employer cost every vacancy posted under this designation computes at publish
     * time, not just this one row. All three default {@code true} (every contribution applies, same as
     * today's behavior) - see V50's migration for the backfill of pre-existing rows.
     */
    @Column(name = "pf_enabled", nullable = false)
    private boolean pfEnabled;

    @Column(name = "esic_enabled", nullable = false)
    private boolean esicEnabled;

    @Column(name = "gratuity_enabled", nullable = false)
    private boolean gratuityEnabled;

    /**
     * Optional ceiling on the total DAILY gross pay a vacancy posted under this designation may offer -
     * {@code null} means no cap. "Daily" is explicit in the name for the same reason as
     * {@code MinimumWageRateSummary.minDailyRate} - a floor and a ceiling, both daily, both money. Same
     * {@code NUMERIC(10, 2)} precision/scale as other money columns in this codebase (e.g.
     * {@code Vacancy.payRate}) - see V50's migration.
     */
    @Column(name = "max_daily_gross_pay_cap", precision = 10, scale = 2)
    private BigDecimal maxDailyGrossPayCap;

    protected Designation() {
        // required by JPA
    }

    public Designation(String name) {
        this.name = name;
        this.status = ActiveStatus.ACTIVE;
        // Matches the DB column defaults (V50) - Hibernate always inserts the Java field's current
        // value (it never relies on the DB DEFAULT firing on its own), so this has to be set here
        // explicitly or a newly-created designation would persist every contribution as OFF.
        this.pfEnabled = true;
        this.esicEnabled = true;
        this.gratuityEnabled = true;
    }

    public void rename(String name) {
        this.name = name;
    }

    public void activate() {
        this.status = ActiveStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = ActiveStatus.INACTIVE;
    }

    public void setImageDocumentId(UUID imageDocumentId) {
        this.imageDocumentId = imageDocumentId;
    }

    /** Nullable: a designation isn't required to carry a minimum-wage classification. */
    public void assignSkillCategory(UUID skillCategoryId) {
        this.skillCategoryId = skillCategoryId;
    }

    /**
     * Full replace of the four statutory-settings fields - same "caller supplies the whole new state"
     * shape as {@link #rename}/the general update, not an individual per-field setter. Validation
     * (rejecting a non-positive {@code maxDailyGrossPayCap}) is the caller's job - see
     * {@code DesignationService.updateStatutorySettings}, same division of responsibility as
     * {@link #assignSkillCategory} and {@code DesignationService.requireSkillCategoryExistsIfPresent}.
     */
    public void updateStatutorySettings(boolean pfEnabled, boolean esicEnabled, boolean gratuityEnabled,
                                         BigDecimal maxDailyGrossPayCap) {
        this.pfEnabled = pfEnabled;
        this.esicEnabled = esicEnabled;
        this.gratuityEnabled = gratuityEnabled;
        this.maxDailyGrossPayCap = maxDailyGrossPayCap;
    }
}
