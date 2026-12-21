package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.Objects;
import java.util.UUID;

/**
 * One tick under "Of which components?" (plan §4.1, §9.2): the component row {@code payStructureComponentId} is
 * worked out on the component identity {@code basePayComponentId}, e.g. HRA = 50% of Basic Pay. It points at the
 * base's IDENTITY, never its name or version row, so a rename never breaks a base. The order is not stored: base
 * names are always shown in calculation order. Never changed after the insert; removing a tick deletes the row.
 */
@Getter
@Entity
@Table(name = "pay_component_base_item")
public class PayComponentBaseItem extends BaseEntity {

    @Column(name = "pay_structure_component_id", nullable = false, updatable = false)
    private UUID payStructureComponentId;

    @Column(name = "base_pay_component_id", nullable = false, updatable = false)
    private UUID basePayComponentId;

    protected PayComponentBaseItem() {
        // required by JPA
    }

    public PayComponentBaseItem(UUID payStructureComponentId, UUID basePayComponentId) {
        this.payStructureComponentId = Objects.requireNonNull(payStructureComponentId, "payStructureComponentId");
        this.basePayComponentId = Objects.requireNonNull(basePayComponentId, "basePayComponentId");
    }
}
