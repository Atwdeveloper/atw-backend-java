package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
class VacancyApplicationLookupServiceImpl implements VacancyApplicationLookupService {

    private final VacancyApplicationRepository applications;
    private final VacancyRepository vacancies;

    VacancyApplicationLookupServiceImpl(VacancyApplicationRepository applications, VacancyRepository vacancies) {
        this.applications = applications;
        this.vacancies = vacancies;
    }

    @Override
    public VacancyApplicationSummary get(UUID vacancyApplicationId) {
        VacancyApplication application = applications.findById(vacancyApplicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy application not found"));
        // Same module, plain findById - not a cross-module reach (see this package's own package-info.java).
        // A missing Vacancy for an existing application's own vacancyId would be a referential-integrity bug
        // (the DB foreign key on vacancy_application.vacancy_id makes it structurally impossible), so this
        // is deliberately an IllegalStateException, never a caller-facing 404 - it should never actually fire.
        Vacancy vacancy = vacancies.findById(application.getVacancyId())
                .orElseThrow(() -> new IllegalStateException(
                        "VacancyApplication " + vacancyApplicationId + " references a missing Vacancy " + application.getVacancyId()));
        return toSummary(application, vacancy);
    }

    @Override
    public boolean exists(UUID vacancyApplicationId) {
        return applications.existsById(vacancyApplicationId);
    }

    @Override
    public Map<UUID, VacancyApplicationSummary> getAll(Collection<UUID> vacancyApplicationIds) {
        if (vacancyApplicationIds.isEmpty()) {
            return Map.of();
        }
        List<VacancyApplication> rows = applications.findAllById(vacancyApplicationIds);
        Map<UUID, Vacancy> vacanciesById = new HashMap<>();
        for (Vacancy vacancy : vacancies.findAllById(rows.stream().map(VacancyApplication::getVacancyId).distinct().toList())) {
            vacanciesById.put(vacancy.getId(), vacancy);
        }
        Map<UUID, VacancyApplicationSummary> result = new HashMap<>();
        for (VacancyApplication application : rows) {
            Vacancy vacancy = vacanciesById.get(application.getVacancyId());
            if (vacancy != null) {
                result.put(application.getId(), toSummary(application, vacancy));
            }
        }
        return result;
    }

    @Override
    public List<UUID> applicationIdsForVacancy(UUID vacancyId) {
        return applications.findIdsByVacancyId(vacancyId);
    }

    @Override
    public List<UUID> applicationIdsForWorker(UUID workerId) {
        return applications.findIdsByWorkerId(workerId);
    }

    @Override
    public List<UUID> applicationIdsForCompany(UUID companyId) {
        return applications.findIdsByVacancyCompanyId(companyId);
    }

    private static VacancyApplicationSummary toSummary(VacancyApplication application, Vacancy vacancy) {
        boolean active = application.getStatus() == VacancyApplicationStatus.ACCEPTED && application.getAssignmentEndedAt() == null;
        return new VacancyApplicationSummary(application.getId(), application.getVacancyId(), application.getWorkerId(),
                vacancy.getCompanyId(), vacancy.getVacancyType(), vacancy.getShiftStartTime(), vacancy.getShiftEndTime(), active);
    }
}
