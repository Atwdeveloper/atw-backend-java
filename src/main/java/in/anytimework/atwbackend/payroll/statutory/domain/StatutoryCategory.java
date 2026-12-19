package in.anytimework.atwbackend.payroll.statutory.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * One statutory category of the single global law: EPF, ESIC, Gratuity, or one a Super Admin adds later
 * (plan §4.2, §9.1). Its rules and rows live in {@link StatutoryCategoryVersion}s, one per effective date.
 * {@code code} is stable (government files use it) and never changes after creation.
 */
@Getter
@Entity
@Table(name = "statutory_category")
public class StatutoryCategory extends BaseEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    protected StatutoryCategory() {
        // required by JPA
    }

    public StatutoryCategory(String code, String name, int displayOrder) {
        this.code = code;
        this.name = name;
        this.displayOrder = displayOrder;
    }
}
