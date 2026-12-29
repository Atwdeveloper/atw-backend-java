package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAssignmentLookup;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * This module's side of payroll's {@link DeductionAssignmentLookup} (the deduction fix) - see that interface's Javadoc
 * for why vacancy supplies the implementation of a type payroll declares. Two queries per 1,000 ids: the assignments,
 * then their vacancies. "Active" is the module's one meaning of it: {@code ACCEPTED} and {@code assignmentEndedAt}
 * still null (see {@code VacancyApplication}).
 */
@Component
@Transactional(readOnly = true)
class DeductionAssignmentLookupAdapter implements DeductionAssignmentLookup {

    /** The most ids one IN list carries. */
    static final int IN_LIST_CHUNK = 1000;

    private final VacancyApplicationRepository applications;
    private final VacancyRepository vacancies;

    DeductionAssignmentLookupAdapter(VacancyApplicationRepository applications, VacancyRepository vacancies) {
        this.applications = applications;
        this.vacancies = vacancies;
    }

    @Override
    public Map<UUID, DeductionAssignment> find(Collection<UUID> vacancyApplicationIds) {
        List<UUID> ids = Objects.requireNonNull(vacancyApplicationIds, "vacancyApplicationIds").stream()
                .filter(Objects::nonNull).distinct().toList();
        Map<UUID, DeductionAssignment> result = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_LIST_CHUNK) {
            List<VacancyApplication> rows = applications.findAllById(
                    ids.subList(from, Math.min(from + IN_LIST_CHUNK, ids.size())));
            Map<UUID, Vacancy> vacanciesById = new HashMap<>();
            vacancies.findAllById(rows.stream().map(VacancyApplication::getVacancyId).distinct().toList())
                    .forEach(v -> vacanciesById.put(v.getId(), v));
            for (VacancyApplication a : rows) {
                Vacancy v = vacanciesById.get(a.getVacancyId());
                if (v != null) {
                    result.put(a.getId(), new DeductionAssignment(a.getId(), v.getId(), v.getVacancyCode(),
                            v.getCompanyId(), a.getWorkerId(), v.getStartDate(), v.getEndDate(),
                            a.getStatus() == VacancyApplicationStatus.ACCEPTED && a.getAssignmentEndedAt() == null,
                            a.getAssignmentEndedAt()));
                }
            }
        }
        return result;
    }

    @Override
    public List<UUID> assignmentIdsOfVacancy(UUID vacancyId) {
        return new ArrayList<>(applications.findIdsByVacancyId(Objects.requireNonNull(vacancyId, "vacancyId")));
    }
}
