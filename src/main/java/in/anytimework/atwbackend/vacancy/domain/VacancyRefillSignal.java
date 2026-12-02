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
 * The queryable auto-refill TRIGGER signal for one {@link Vacancy} - see {@code vacancy.application.
 * VacancyRefillSignalService}'s own class Javadoc for the full business rule and why this is a signal to
 * be queried/acted on by a later phase, not an actual candidate-outreach/notification engine (explicitly
 * out of scope this round - see the governing spec's own Sec 6.5 and this module's task brief).
 *
 * <p>{@code vacancyId} is a plain UUID with a REAL database foreign key, {@code ON DELETE CASCADE}
 * ({@code V56__vacancy_refill_signal.sql}) - unlike every other {@code vacancy_id} column in this module
 * (always a plain UUID, cross-module-reference convention, no JPA relationship), this row has no life of
 * its own beyond its one owning vacancy, exactly like {@code vacancy_status_history}'s identical choice;
 * it is intra-module data (owned entirely by THIS module), not a cross-module reference, so a direct FK
 * is the correct, not merely convenient, choice here.</p>
 *
 * <p>{@code triggeredReason} reuses {@link AssignmentEndedReason} as its source of truth (stored as a
 * plain {@code VARCHAR}, no DB {@code CHECK} enumerating its values - same convention as every other
 * enum-backed column in this schema) - whichever reason the worker's assignment ended for is exactly why
 * this vacancy's slot needs a replacement. At most one {@code OPEN} row should ever exist per vacancy
 * (enforced by a partial unique index, see the migration) - {@code VacancyRefillSignalService} also
 * checks-before-insert as a defense-in-depth backstop, the same "service checks first, DB constraint is
 * the structural guarantee" discipline this codebase uses throughout.</p>
 */
@Getter
@Entity
@Table(name = "vacancy_refill_signal")
public class VacancyRefillSignal extends BaseEntity {

    @Column(name = "vacancy_id", nullable = false)
    private UUID vacancyId;

    @Column(name = "triggered_at", nullable = false)
    private Instant triggeredAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "triggered_reason", nullable = false, length = 30)
    private AssignmentEndedReason triggeredReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private VacancyRefillSignalStatus status;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected VacancyRefillSignal() {
        // required by JPA
    }

    /** A freshly-raised signal always starts {@code OPEN} - see class Javadoc. */
    public VacancyRefillSignal(UUID vacancyId, Instant triggeredAt, AssignmentEndedReason triggeredReason) {
        this.vacancyId = vacancyId;
        this.triggeredAt = triggeredAt;
        this.triggeredReason = triggeredReason;
        this.status = VacancyRefillSignalStatus.OPEN;
    }

    /**
     * Marks this signal fulfilled - a replacement worker was actually assigned
     * ({@code VacancyApplicationService#directAssign}). A plain "dumb setter", not self-validating
     * (whether this signal is still OPEN is the caller's job to have already checked) - same convention
     * as every other lifecycle mutator in this module.
     */
    public void close(Instant closedAt) {
        this.status = VacancyRefillSignalStatus.CLOSED;
        this.closedAt = closedAt;
    }
}
