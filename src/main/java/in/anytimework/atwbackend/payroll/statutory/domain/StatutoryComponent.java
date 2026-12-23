package in.anytimework.atwbackend.payroll.statutory.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/**
 * The IDENTITY of one flat statutory row, e.g. "Employee PF" - the same across versions (plan §9.1). Everything
 * that can change from a date (name, paid by, report field, active, rate, ...) lives on its
 * {@link StatutoryComponentRate} row in each version, so a rename never breaks a link: an age rule's
 * "move to" and every saved credit point at this identity.
 */
@Getter
@Entity
@Table(name = "statutory_component")
public class StatutoryComponent extends BaseEntity {

    @Column(name = "statutory_category_id", nullable = false, updatable = false)
    private UUID statutoryCategoryId;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    protected StatutoryComponent() {
        // required by JPA
    }

    public StatutoryComponent(UUID statutoryCategoryId, int displayOrder) {
        this.statutoryCategoryId = statutoryCategoryId;
        this.displayOrder = displayOrder;
    }
}
