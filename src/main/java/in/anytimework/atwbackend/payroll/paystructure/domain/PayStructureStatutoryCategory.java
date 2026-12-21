package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.Objects;
import java.util.UUID;

/**
 * One cell of the switch row "Statutory that applies to this type" (plan §4.1, §11 rule 10): whether the statutory
 * category {@code statutoryCategoryId} applies in the version {@code payStructureVersionId}. No row means OFF, so a
 * category created later starts off in every version until someone switches it on. The services write one explicit
 * row per category they are given (design D9).
 */
@Getter
@Entity
@Table(name = "pay_structure_statutory_category")
public class PayStructureStatutoryCategory extends BaseEntity {

    @Column(name = "pay_structure_version_id", nullable = false, updatable = false)
    private UUID payStructureVersionId;

    @Column(name = "statutory_category_id", nullable = false, updatable = false)
    private UUID statutoryCategoryId;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    protected PayStructureStatutoryCategory() {
        // required by JPA
    }

    public PayStructureStatutoryCategory(UUID payStructureVersionId, UUID statutoryCategoryId, boolean enabled) {
        this.payStructureVersionId = Objects.requireNonNull(payStructureVersionId, "payStructureVersionId");
        this.statutoryCategoryId = Objects.requireNonNull(statutoryCategoryId, "statutoryCategoryId");
        this.enabled = enabled;
    }

    /** Switches the category on or off in this (draft) version. */
    public void changeEnabled(boolean newEnabled) {
        this.enabled = newEnabled;
    }
}
