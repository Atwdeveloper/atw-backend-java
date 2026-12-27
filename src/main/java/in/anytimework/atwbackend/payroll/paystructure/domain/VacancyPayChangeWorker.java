package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.Objects;
import java.util.UUID;

/**
 * One worker to tell about one {@link VacancyPayChange} (table {@code vacancy_pay_change_worker}, V89; payroll redesign
 * step 2e, owner decision AW-3): a worker assigned to a changed vacancy on the day the change was saved. There is no
 * worker channel yet (no worker app or SMS template), so nothing is sent: the rows keep whom to tell, and the change's
 * {@link VacancyPayChange#getWorkersToNotify()} counts them (each worker once).
 *
 * <p>Written with the change, in its transaction, and never edited (every column is insert-only). One row per change,
 * vacancy and worker ({@code uq_vacancy_pay_change_worker}). A row goes away only with its worker (the foreign key
 * cascades): it says whom to tell, nothing more.</p>
 */
@Getter
@Entity
@Table(name = "vacancy_pay_change_worker")
public class VacancyPayChangeWorker extends BaseEntity {

    /** The change ({@code vacancy_pay_change}). */
    @Column(name = "vacancy_pay_change_id", nullable = false, updatable = false)
    private UUID vacancyPayChangeId;

    /** The changed vacancy the worker was assigned to. */
    @Column(name = "vacancy_id", nullable = false, updatable = false)
    private UUID vacancyId;

    /** The worker to tell. */
    @Column(name = "worker_id", nullable = false, updatable = false)
    private UUID workerId;

    protected VacancyPayChangeWorker() {
        // required by JPA
    }

    public VacancyPayChangeWorker(UUID vacancyPayChangeId, UUID vacancyId, UUID workerId) {
        this.vacancyPayChangeId = Objects.requireNonNull(vacancyPayChangeId, "vacancyPayChangeId");
        this.vacancyId = Objects.requireNonNull(vacancyId, "vacancyId");
        this.workerId = Objects.requireNonNull(workerId, "workerId");
    }
}
