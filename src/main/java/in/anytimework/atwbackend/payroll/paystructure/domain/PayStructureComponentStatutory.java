package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.Objects;
import java.util.UUID;

/**
 * One statutory tick (plan §4.1 "Tick columns"): the component row {@code payStructureComponentId} is part of the
 * base of the statutory category {@code statutoryCategoryId} (EPF, ESIC, Gratuity, ... from step 1a). A row means
 * "ticked"; no row means not ticked. Never changed after the insert; unticking deletes the row.
 */
@Getter
@Entity
@Table(name = "pay_structure_component_statutory")
public class PayStructureComponentStatutory extends BaseEntity {

    @Column(name = "pay_structure_component_id", nullable = false, updatable = false)
    private UUID payStructureComponentId;

    @Column(name = "statutory_category_id", nullable = false, updatable = false)
    private UUID statutoryCategoryId;

    protected PayStructureComponentStatutory() {
        // required by JPA
    }

    public PayStructureComponentStatutory(UUID payStructureComponentId, UUID statutoryCategoryId) {
        this.payStructureComponentId = Objects.requireNonNull(payStructureComponentId, "payStructureComponentId");
        this.statutoryCategoryId = Objects.requireNonNull(statutoryCategoryId, "statutoryCategoryId");
    }
}
