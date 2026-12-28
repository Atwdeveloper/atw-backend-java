package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/**
 * The workers each pay terms change must reach ({@link VacancyPayChangeWorker}, V89; payroll redesign step 2e). Both
 * reads use the unique index {@code uq_vacancy_pay_change_worker}, whose first column is the change.
 */
public interface VacancyPayChangeWorkerRepository extends JpaRepository<VacancyPayChangeWorker, UUID> {

    /** The change's rows: one per changed vacancy and worker assigned to it when the change was saved. */
    List<VacancyPayChangeWorker> findByVacancyPayChangeId(UUID id);

    /** How many rows the change has (a worker on two changed vacancies counts twice). */
    long countByVacancyPayChangeId(UUID id);
}
