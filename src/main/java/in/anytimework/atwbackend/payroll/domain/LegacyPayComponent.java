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
 * A row of the OLD pay component catalog (e.g. {@code BONUS}, {@code EL}, {@code HRA}), from before the payroll
 * redesign. Read-only since redesign step 1b: V69 renamed the table to {@code legacy_pay_component} and step 1b
 * deleted its admin API, so nothing in code creates or changes these rows any more. The only reader left is
 * {@code PayComponentLookupService.wageBaseExcludedComponentCodes}, which the old engine (vacancy publish and
 * {@code PayrollCreditService}) still calls; step 1f deletes this class, its table and that lookup together with
 * the old engine.
 *
 * <p>Renamed from {@code PayComponent} in step 1b because the redesign's new
 * {@code payroll.paystructure.domain.PayComponent} (the identity of a component inside a Pay Structure) needs
 * that name: Hibernate refuses two entities with the same simple name, and Spring would see two
 * {@code payComponentRepository} beans. {@code code} is the stable key returned by the lookup (the old split
 * calculators compare it against literals such as {@code "BONUS"}); {@code name} was the display label.</p>
 */
@Getter
@Entity
@Table(name = "legacy_pay_component")
public class LegacyPayComponent extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 40)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected LegacyPayComponent() {
        // required by JPA
    }

    /** Kept for the lookup's unit test, which builds rows in memory; production code never creates one. */
    public LegacyPayComponent(String code, String name, int displayOrder) {
        this.code = code;
        this.name = name;
        this.displayOrder = displayOrder;
        this.status = ActiveStatus.ACTIVE;
    }
}
