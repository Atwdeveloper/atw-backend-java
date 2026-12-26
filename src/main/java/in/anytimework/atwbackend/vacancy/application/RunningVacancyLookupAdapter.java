package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * This module's side of payroll's {@link RunningVacancyLookup} (payroll redesign step 2d) - see that interface's
 * Javadoc for why vacancy supplies the implementation of a type payroll declares.
 *
 * <p>A few queries whatever the number of vacancies: one for the running vacancies, then one per 1,000 of them for
 * the workers of their active assignments. "Active" is the module's one meaning of it: {@code ACCEPTED} and
 * {@code assignmentEndedAt} still null (see {@code VacancyApplication}). {@link #payFacts} reuses
 * {@code VacancyService.toPayFacts}, the very facts the vacancy's cost preview sends, so a payroll estimate and the
 * cost box always quote the same thing.</p>
 */
@Component
@Transactional(readOnly = true)
class RunningVacancyLookupAdapter implements RunningVacancyLookup {

    /** The most ids one IN list carries. */
    static final int IN_LIST_CHUNK = 1000;

    private final VacancyRepository vacancies;
    private final VacancyApplicationRepository applications;

    RunningVacancyLookupAdapter(VacancyRepository vacancies, VacancyApplicationRepository applications) {
        this.vacancies = vacancies;
        this.applications = applications;
    }

    @Override
    public List<RunningVacancy> findPublishedRunningOnOrAfter(LocalDate date) {
        List<VacancyRepository.RunningVacancyRow> rows =
                vacancies.findPublishedEndingOnOrAfter(Objects.requireNonNull(date, "date"));
        Map<UUID, Set<UUID>> workers = activeWorkersByVacancy(
                rows.stream().map(VacancyRepository.RunningVacancyRow::getId).toList());
        return rows.stream()
                .map(row -> new RunningVacancy(row.getId(), row.getVacancyCode(), row.getCompanyId(),
                        row.getCompanyAddressId(), row.getDesignationId(),
                        PayStructureType.valueOf(row.getVacancyType().name()), row.getStartDate(), row.getEndDate(),
                        row.getShiftStartTime(), row.getShiftEndTime(), workers.getOrDefault(row.getId(), Set.of())))
                .toList();
    }

    @Override
    public Map<UUID, VacancyPayFacts> payFacts(Collection<UUID> vacancyIds) {
        List<UUID> ids = Objects.requireNonNull(vacancyIds, "vacancyIds").stream()
                .filter(Objects::nonNull).distinct().toList();
        Map<UUID, VacancyPayFacts> facts = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_LIST_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(from + IN_LIST_CHUNK, ids.size()));
            // The company's picks load in batches (Vacancy.payValues), not one query per vacancy.
            for (Vacancy vacancy : vacancies.findAllById(chunk)) {
                facts.put(vacancy.getId(), VacancyService.toPayFacts(vacancy));
            }
        }
        return facts;
    }

    /** The workers of the active assignments of these vacancies, by vacancy; a vacancy with none is left out. */
    private Map<UUID, Set<UUID>> activeWorkersByVacancy(List<UUID> vacancyIds) {
        Map<UUID, Set<UUID>> workers = new HashMap<>();
        for (int from = 0; from < vacancyIds.size(); from += IN_LIST_CHUNK) {
            List<UUID> chunk = vacancyIds.subList(from, Math.min(from + IN_LIST_CHUNK, vacancyIds.size()));
            for (VacancyApplicationRepository.AssignedWorkerRow row : applications
                    .findWorkerIdsByVacancyIdInAndStatusAndAssignmentEndedAtIsNull(chunk,
                            VacancyApplicationStatus.ACCEPTED)) {
                workers.computeIfAbsent(row.getVacancyId(), id -> new HashSet<>()).add(row.getWorkerId());
            }
        }
        return workers;
    }
}
