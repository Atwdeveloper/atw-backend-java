package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/**
 * One Pay Structure, the "recipe" for a vacancy type (plan §4.1, §9.2). Its content lives in its versions
 * ({@link PayStructureVersion}); this row is only the anchor they hang from. In step 1b there is exactly one global
 * structure per type ({@code companyId} and {@code vacancyId} stay NULL until Phase 3), created by V69's seed.
 *
 * <p><strong>Its JPA {@code version} is the draft's revision</strong> (design D16): every draft write locks this row
 * ({@code PayStructureRepository.findByIdForUpdate}) and then bumps the number with
 * {@code PayStructureRepository.bumpRevision}, a compare-and-bump UPDATE that fails when someone else changed the
 * draft first. That bump is the ONLY writer of this row in step 1b, which is why this class has no mutators: after
 * the bump the loaded entity is detached and its {@code version} is stale, so saving it through JPA would throw an
 * optimistic-lock error.</p>
 */
@Getter
@Entity
@Table(name = "pay_structure")
public class PayStructure extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "vacancy_type", nullable = false, updatable = false, length = 20)
    private PayStructureType vacancyType;

    /** Phase 3 (a company's own recipe); always NULL in step 1b. */
    @Column(name = "company_id", updatable = false)
    private UUID companyId;

    /** Phase 3 (one vacancy's own recipe); always NULL in step 1b. */
    @Column(name = "vacancy_id", updatable = false)
    private UUID vacancyId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected PayStructure() {
        // required by JPA
    }

    /** The draft's revision as the API shows it: this row's JPA {@code version} (design D16). */
    public long revision() {
        return getVersion();
    }
}
