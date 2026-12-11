package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * A pay component catalog entry (e.g. {@code BONUS}, {@code EL} allowance, {@code NIGHT_ALLOWANCE}) - a
 * component either exists or it doesn't, so unlike {@link PayrollRate}/{@link PayrollSetting} this is
 * deliberately NOT effective-dated/versioned: there is no "history of what this component used to be",
 * only its current {@code name}/{@code displayOrder}/{@code status}. {@code code} is the stable,
 * immutable, machine-referenced key (e.g. read by {@link PayComponentStatutoryMapping#getPayComponentId()}
 * joins, and returned by {@code PayComponentLookupService.wageBaseExcludedComponentCodes}); {@code name}
 * is the admin/display label.
 *
 * <p>Deliberately seeded with only {@code BONUS}/{@code EL}/{@code NIGHT_ALLOWANCE} this phase - not the
 * full Basic/HRA/Conveyance/Overtime component set, since those have no corresponding stored amount
 * anywhere yet in this codebase and would be unused placeholders; a later phase adds them when it actually
 * needs them (see {@code V49__payroll.sql}'s migration comment).</p>
 */
@Getter
@Entity
@Table(name = "pay_component")
public class PayComponent extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 40)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected PayComponent() {
        // required by JPA
    }

    public PayComponent(String code, String name, int displayOrder) {
        this.code = code;
        this.name = name;
        this.displayOrder = displayOrder;
        this.status = ActiveStatus.ACTIVE;
    }

    public void activate() {
        this.status = ActiveStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = ActiveStatus.INACTIVE;
    }
}
