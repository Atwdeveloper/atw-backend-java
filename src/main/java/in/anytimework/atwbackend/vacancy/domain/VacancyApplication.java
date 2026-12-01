package in.anytimework.atwbackend.vacancy.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.util.UUID;

/**
 * One worker's application-or-assignment against one {@link Vacancy}.
 *
 * <p><strong>Phase 2 scope - schema only.</strong> {@code V45__vacancy.sql} creates this table now
 * (forward FK consistency - {@code vacancy}/{@code worker} already exist to reference), but no
 * service, controller, or business logic is built this round, by design: the real direct-assign
 * workflow (e.g. whether a true {@code PENDING} state is ever reachable, or every row Phase 2 writes
 * arrives already-decided) is not yet confirmed - see the migration's own comment. This entity
 * therefore has only the constructor needed to represent a freshly-created, undecided row faithfully;
 * no transition method ({@code accept}/{@code reject}/{@code withdraw}/assignment) is added
 * speculatively ahead of that design being confirmed.</p>
 *
 * <p>{@code vacancyId}/{@code workerId} are plain UUIDs - {@code worker} is a different module, and
 * {@code vacancy} (same module) is deliberately kept as a plain id here too, consistent with how
 * {@link Vacancy} itself never holds a collection of its applications (the FK direction is
 * child-to-parent only, same reasoning as every other satellite table in this codebase).</p>
 */
@Getter
@Entity
@Table(name = "vacancy_application")
public class VacancyApplication extends BaseEntity {

    @Column(name = "vacancy_id", nullable = false)
    private UUID vacancyId;

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private VacancyApplicationStatus status;

    @Column(name = "assigned_by_admin_id")
    private UUID assignedByAdminId;

    @Column(name = "responded_at")
    private Instant respondedAt;

    protected VacancyApplication() {
        // required by JPA
    }

    /** A fresh, undecided application - {@code status} starts {@link VacancyApplicationStatus#PENDING}, matching the DB default. */
    public VacancyApplication(UUID vacancyId, UUID workerId) {
        this.vacancyId = vacancyId;
        this.workerId = workerId;
        this.status = VacancyApplicationStatus.PENDING;
    }
}
