package in.anytimework.atwbackend.vacancy.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/**
 * The single cancellation event for one {@link Vacancy} - at most one row per vacancy
 * ({@code UNIQUE(vacancy_id)}), since {@link VacancyStatus#CANCELLED} is terminal with no transition
 * back out. {@code tierId} is nullable: a cancellation before any worker joined may carry no fee tier
 * at all - {@code null} is treated as "no fee", not "not yet decided".
 *
 * <p><strong>Phase 2 scope - schema only.</strong> See {@link VacancyCancellationTier}'s class
 * Javadoc for the same caveat - the real cancellation workflow is not yet confirmed design. This
 * entity is accordingly immutable after creation (no mutator beyond the constructor): once a
 * cancellation is confirmed design, Phase 2 adds whatever behavior that design actually calls for
 * rather than this phase guessing at it.</p>
 */
@Getter
@Entity
@Table(name = "vacancy_cancellation")
public class VacancyCancellation extends BaseEntity {

    @Column(name = "vacancy_id", nullable = false, unique = true)
    private UUID vacancyId;

    @Column(name = "tier_id")
    private UUID tierId;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "cancelled_by_admin_id")
    private UUID cancelledByAdminId;

    protected VacancyCancellation() {
        // required by JPA
    }

    public VacancyCancellation(UUID vacancyId, UUID tierId, String reason, UUID cancelledByAdminId) {
        this.vacancyId = vacancyId;
        this.tierId = tierId;
        this.reason = reason;
        this.cancelledByAdminId = cancelledByAdminId;
    }
}
