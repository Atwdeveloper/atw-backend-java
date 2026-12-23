package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One component's settings inside one Pay Structure version (plan §9.2): its name, payslip name, method, value,
 * company limits and flags. It belongs to a version ({@code payStructureVersionId}) and points at the component's
 * identity ({@code payComponentId}, a {@link PayComponent}). Its base items and statutory ticks are separate rows
 * ({@link PayComponentBaseItem}, {@link PayStructureComponentStatutory}).
 *
 * <p>The services never edit fields one by one: they build a {@link ComponentSpec} (the in-memory form the rule
 * checker approved) and copy it in with {@link #create} or {@link #applySettings}, so what is saved is exactly what
 * was checked. {@link #toSpec} goes the other way when a version is loaded.</p>
 *
 * <p>{@code section} and {@code kind} are copies of the identity's, never changed after the insert. They are here
 * because a database CHECK can only read its own row (for example "only Overtime Pay has starts-after hours"), and
 * the composite foreign key {@code fk_pay_structure_component_identity} keeps them equal to the identity's.</p>
 */
@Getter
@Entity
@Table(name = "pay_structure_component")
public class PayStructureComponent extends BaseEntity {

    @Column(name = "pay_structure_version_id", nullable = false, updatable = false)
    private UUID payStructureVersionId;

    @Column(name = "pay_component_id", nullable = false, updatable = false)
    private UUID payComponentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "section", nullable = false, updatable = false, length = 30)
    private PaySection section;

    @Enumerated(EnumType.STRING)
    @Column(name = "component_kind", nullable = false, updatable = false, length = 40)
    private ComponentKind kind;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "payslip_name", nullable = false, length = 100)
    private String payslipName;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "calculation_method", length = 30)
    private CalculationMethod calculationMethod;

    @Column(name = "value", precision = 14, scale = 4)
    private BigDecimal value;

    @Column(name = "inside_pay_rate", nullable = false)
    private boolean insidePayRate;

    @Column(name = "company_min", precision = 14, scale = 4)
    private BigDecimal companyMin;

    @Column(name = "company_max", precision = 14, scale = 4)
    private BigDecimal companyMax;

    @Column(name = "counts_as_wages", nullable = false)
    private boolean countsAsWages;

    @Column(name = "apply_bonus_ceiling", nullable = false)
    private boolean applyBonusCeiling;

    @Enumerated(EnumType.STRING)
    @Column(name = "paid_when", length = 30)
    private PayEvent paidWhen;

    @Column(name = "starts_after_hours_default")
    private Integer startsAfterHoursDefault;

    @Column(name = "starts_after_hours_min")
    private Integer startsAfterHoursMin;

    @Column(name = "starts_after_hours_max")
    private Integer startsAfterHoursMax;

    protected PayStructureComponent() {
        // required by JPA
    }

    private PayStructureComponent(UUID payStructureVersionId, ComponentSpec spec) {
        this.payStructureVersionId = Objects.requireNonNull(payStructureVersionId, "payStructureVersionId");
        this.payComponentId = spec.componentId();
        this.section = spec.section();
        this.kind = spec.kind();
        copySettings(spec);
    }

    /**
     * The row for {@code spec}'s component in this version. {@code spec.componentId()} must be the id of a saved
     * {@link PayComponent} of the same kind (the composite foreign key refuses anything else).
     */
    public static PayStructureComponent create(UUID payStructureVersionId, ComponentSpec spec) {
        return new PayStructureComponent(payStructureVersionId, Objects.requireNonNull(spec, "spec"));
    }

    /**
     * Copies every setting of {@code spec} in: name, payslip name, active flag, display order, method, value, inside
     * flag, limits, wages flag, ceiling tick, "paid when" and "starts after". Base items and ticks are separate rows
     * and are not touched here. The spec must be for this row's identity.
     */
    public void applySettings(ComponentSpec spec) {
        Objects.requireNonNull(spec, "spec");
        if (!payComponentId.equals(spec.componentId()) || kind != spec.kind()) {
            throw new IllegalArgumentException("The settings are for component " + spec.componentId() + " ("
                    + spec.kind() + "), not for " + payComponentId + " (" + kind + ")");
        }
        copySettings(spec);
    }

    /** Status toggle: makes the component active or inactive in this version. */
    public void changeActive(boolean newActive) {
        this.active = newActive;
    }

    /** Reorder: moves the component to another display order inside its section. */
    public void moveTo(int newDisplayOrder) {
        this.displayOrder = newDisplayOrder;
    }

    /** This row as a {@link ComponentSpec}, with its base items and ticks (identity and category ids) passed in. */
    public ComponentSpec toSpec(Set<UUID> baseComponentIds, Set<UUID> statutoryCategoryIds) {
        StartsAfter startsAfter = startsAfterHoursDefault == null
                ? null
                : new StartsAfter(startsAfterHoursDefault, startsAfterHoursMin, startsAfterHoursMax);
        return new ComponentSpec(payComponentId, kind, name, payslipName, active, displayOrder, calculationMethod, value,
                insidePayRate, companyMin, companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds,
                applyBonusCeiling, paidWhen, startsAfter);
    }

    private void copySettings(ComponentSpec spec) {
        this.name = spec.name();
        this.payslipName = spec.payslipName();
        this.active = spec.active();
        this.displayOrder = spec.displayOrder();
        this.calculationMethod = spec.method();
        this.value = spec.value();
        this.insidePayRate = spec.insidePayRate();
        this.companyMin = spec.companyMin();
        this.companyMax = spec.companyMax();
        this.countsAsWages = spec.countsAsWages();
        this.applyBonusCeiling = spec.applyBonusCeiling();
        this.paidWhen = spec.paidWhen();
        StartsAfter startsAfter = spec.startsAfter();
        this.startsAfterHoursDefault = startsAfter == null ? null : startsAfter.defaultHours();
        this.startsAfterHoursMin = startsAfter == null ? null : startsAfter.minHours();
        this.startsAfterHoursMax = startsAfter == null ? null : startsAfter.maxHours();
    }
}
