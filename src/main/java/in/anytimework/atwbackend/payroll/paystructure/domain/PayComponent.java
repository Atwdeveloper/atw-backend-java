package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.Objects;
import java.util.UUID;

/**
 * The IDENTITY of a component inside one Pay Structure (plan §9.2): "this structure's Basic Pay", the same in every
 * version. Everything that must survive a rename points here, never at a name or a version row: base items, (from
 * step 1e) company values and vacancy locks, and reports. Its id is the {@code componentId} the API uses everywhere
 * (design D15). Name, value and every other setting live per version in {@link PayStructureComponent}.
 *
 * <p>Nothing about an identity ever changes, so there are no mutators. Section and kind follow from each other
 * (database CHECK {@code chk_pay_component_kind_section}), and there is at most one identity per built-in kind per
 * structure (unique index {@code uq_pay_component_structure_built_in_kind}).</p>
 *
 * <p>Payroll credits point here too: each earning line of a credit ({@code payroll_credit_earning}, step 1f) names
 * the component it paid. The pre-redesign component catalog that V69 moved aside to {@code legacy_pay_component} was
 * dropped with the old engine in step 1f (V74), so this is the only pay component left.</p>
 */
@Getter
@Entity
@Table(name = "pay_component")
public class PayComponent extends BaseEntity {

    @Column(name = "pay_structure_id", nullable = false, updatable = false)
    private UUID payStructureId;

    @Enumerated(EnumType.STRING)
    @Column(name = "section", nullable = false, updatable = false, length = 30)
    private PaySection section;

    @Enumerated(EnumType.STRING)
    @Column(name = "component_kind", nullable = false, updatable = false, length = 40)
    private ComponentKind kind;

    @Column(name = "built_in", nullable = false, updatable = false)
    private boolean builtIn;

    protected PayComponent() {
        // required by JPA
    }

    private PayComponent(UUID payStructureId, ComponentKind kind) {
        this.payStructureId = Objects.requireNonNull(payStructureId, "payStructureId");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.section = kind.section();
        this.builtIn = kind.builtIn();
    }

    /**
     * A new identity of this kind in this structure; section and built-in flag follow from the kind. The id is
     * generated when it is saved ({@code repository.save(...)} returns it at once, before any flush), so save the
     * identity before building the version row that points at it.
     */
    public static PayComponent create(UUID payStructureId, ComponentKind kind) {
        return new PayComponent(payStructureId, kind);
    }
}
