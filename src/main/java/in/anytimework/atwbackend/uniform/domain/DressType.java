package in.anytimework.atwbackend.uniform.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * Admin-manageable uniform classification (Shirt, Trousers, Cap, ...) - purely a catalog grouping for
 * {@link UniformItem}. Unlike {@code masterdata.domain.SkillCategory}/{@code Designation}, deliberately
 * has NO generated {@code code} column: this is a small, admin-curated reference list with no external
 * report, export, or import process that needs a stable short code to key off of.
 */
@Getter
@Entity
@Table(name = "dress_type")
public class DressType extends BaseEntity {

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected DressType() {
        // required by JPA
    }

    public DressType(String name) {
        this.name = name;
        this.status = ActiveStatus.ACTIVE;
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
}
