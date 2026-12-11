package in.anytimework.atwbackend.uniform.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One priced entry in ATW's uniform catalog - the master price list requirement #10 describes, alongside
 * other admin masters like designations/skills. {@code dressTypeId} is a plain UUID into this SAME
 * module's own {@link DressType} (a real Postgres FK, {@code ON DELETE RESTRICT} - see V59's migration),
 * never a JPA {@code @ManyToOne} - this codebase's standing convention even for a same-module parent
 * reference (mirrors {@code masterdata.domain.Skill#designationId}). {@code price} is ATW-admin-set, never
 * company-set (requirement #4) - there is no company-facing price override anywhere in this module.
 *
 * <p>{@code name} is unique only WITHIN its {@code dressTypeId} (see {@code UniformItemRepository}) - two
 * different dress types may each have an item literally named "Standard" without conflict, the same
 * per-parent-scoped uniqueness {@code Skill} already applies against {@code designationId}.</p>
 */
@Getter
@Entity
@Table(name = "uniform_item")
public class UniformItem extends BaseEntity {

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "dress_type_id", nullable = false)
    private UUID dressTypeId;

    @Column(name = "price", nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected UniformItem() {
        // required by JPA
    }

    public UniformItem(String name, UUID dressTypeId, BigDecimal price) {
        this.name = name;
        this.dressTypeId = dressTypeId;
        this.price = price;
        this.status = ActiveStatus.ACTIVE;
    }

    public void update(String name, UUID dressTypeId, BigDecimal price) {
        this.name = name;
        this.dressTypeId = dressTypeId;
        this.price = price;
    }

    public void activate() {
        this.status = ActiveStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = ActiveStatus.INACTIVE;
    }
}
