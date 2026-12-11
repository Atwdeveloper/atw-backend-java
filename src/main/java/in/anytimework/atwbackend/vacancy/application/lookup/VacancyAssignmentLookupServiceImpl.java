package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.application.VacancyRefillSignalService;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Implements both {@link VacancyAssignmentLookupService} (reads) and {@link VacancyAssignmentEndingService}
 * (the one write) in a single class - both need the identical pair of repositories, so one impl avoids
 * duplicating that wiring. Package-private, same visibility convention as every other
 * {@code *LookupServiceImpl} in this codebase. Replaces the former, separate {@code
 * VacancyScheduleLookupServiceImpl}/{@code VacancyApplicationLookupServiceImpl} pair (see
 * {@link VacancyAssignmentSummary}'s own class Javadoc for why those two were consolidated).
 */
@Service
@Transactional(readOnly = true)
class VacancyAssignmentLookupServiceImpl implements VacancyAssignmentLookupService, VacancyAssignmentEndingService {

    private final VacancyApplicationRepository applications;
    private final VacancyRepository vacancies;
    private final VacancyRefillSignalService refillSignalService;
    private final Clock clock;

    VacancyAssignmentLookupServiceImpl(VacancyApplicationRepository applications, VacancyRepository vacancies,
                                       VacancyRefillSignalService refillSignalService, Clock clock) {
        this.applications = applications;
        this.vacancies = vacancies;
        this.refillSignalService = refillSignalService;
        this.clock = clock;
    }

    @Override
    public VacancyAssignmentSummary get(UUID vacancyApplicationId) {
        VacancyApplication application = applications.findById(vacancyApplicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy application not found"));
        Vacancy vacancy = findOwningVacancyOrThrow(application);
        return toSummary(application, vacancy);
    }

    @Override
    public boolean exists(UUID vacancyApplicationId) {
        return applications.existsById(vacancyApplicationId);
    }

    @Override
    public Map<UUID, VacancyAssignmentSummary> getAll(Collection<UUID> vacancyApplicationIds) {
        if (vacancyApplicationIds.isEmpty()) {
            return Map.of();
        }
        List<VacancyApplication> rows = applications.findAllById(vacancyApplicationIds);
        Map<UUID, Vacancy> vacanciesById = new HashMap<>();
        for (Vacancy vacancy : vacancies.findAllById(rows.stream().map(VacancyApplication::getVacancyId).distinct().toList())) {
            vacanciesById.put(vacancy.getId(), vacancy);
        }
        Map<UUID, VacancyAssignmentSummary> result = new HashMap<>();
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

    @Override
    public List<UUID> findActiveAssignmentIds() {
        return applications.findIdsByStatusAndAssignmentEndedAtIsNull(VacancyApplicationStatus.ACCEPTED);
    }

    /**
     * Mirrors {@code VacancyApplicationService#removeWorker}'s exact concurrency discipline: locks the
     * PARENT vacancy row first ({@link VacancyRepository#findByIdForUpdate}), before ever touching the
     * {@code VacancyApplication} row, and holds that lock for the rest of the transaction - so this can
     * never race a concurrent {@code directAssign}/{@code removeWorker}/another {@code endAssignment} call
     * against the same vacancy into a corrupted {@code headcountFilled}.
     */
    /**
     * From this phase: also calls {@link VacancyRefillSignalService#triggerIfEligible} right after the
     * decrement, under the same already-held vacancy lock - this is the single entry point BOTH the
     * attendance module's system-driven endings (AUTO_EXIT_ABSENCE/DAY1_NO_SHOW) AND
     * {@code VacancyService.update}'s end-date-extension overlap check (EXTENSION_CONFLICT) call through,
     * so wiring the trigger here covers every caller at once.
     */
    @Override
    @Transactional
    public void endAssignment(UUID vacancyId, UUID workerId, AssignmentEndedReason reason) {
        Vacancy vacancy = vacancies.findByIdForUpdate(vacancyId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy not found"));
        VacancyApplication application = applications
                .findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)
                .orElseThrow(() -> new BusinessRuleException("This worker has no currently-active assignment on this vacancy."));

        application.recordAttendanceDrivenEnd(clock.instant(), reason);
        applications.save(application);

        vacancy.decrementHeadcountFilled();
        vacancies.save(vacancy);
        refillSignalService.triggerIfEligible(vacancy, reason);
    }

    private Vacancy findOwningVacancyOrThrow(VacancyApplication application) {
        // Same module, plain findById - not a cross-module reach (vacancy.domain is this interface's own
        // module's internals). A missing Vacancy for an existing application's own vacancyId would be a
        // referential-integrity bug (the DB foreign key makes it structurally impossible), so this is
        // deliberately an IllegalStateException, never a caller-facing 404.
        return vacancies.findById(application.getVacancyId())
                .orElseThrow(() -> new IllegalStateException(
                        "VacancyApplication " + application.getId() + " references a missing Vacancy " + application.getVacancyId()));
    }

    private static VacancyAssignmentSummary toSummary(VacancyApplication application, Vacancy vacancy) {
        boolean active = application.getStatus() == VacancyApplicationStatus.ACCEPTED && application.getAssignmentEndedAt() == null;
        Instant startedAt = application.getRespondedAt() != null ? application.getRespondedAt() : application.getCreatedAt();
        Set<DayOfWeek> weekOffDays = EnumSet.noneOf(DayOfWeek.class);
        for (String day : vacancy.getWeekOffDays()) {
            weekOffDays.add(DayOfWeek.valueOf(day));
        }
        return new VacancyAssignmentSummary(application.getId(), application.getVacancyId(), application.getWorkerId(),
                vacancy.getCompanyId(), active, startedAt, vacancy.getVacancyType(), vacancy.getShiftStartTime(),
                vacancy.getShiftEndTime(), weekOffDays, vacancy.getPayRate(), vacancy.getBonusPercent(), vacancy.getElAmount(),
                vacancy.isOvertimeAllowed(), vacancy.getOvertimeRateMultiplier(), vacancy.getOvertimeMinimumHours(),
                vacancy.getOvertimeBase(), vacancy.getPayoutFrequency(), vacancy.getTrialPeriodDays(), vacancy.getTrialPeriodHours(),
                vacancy.isTrialPeriodPaid(), vacancy.isAutoRefillEnabled(), vacancy.getEndDate(), vacancy.getDesignationId(),
                vacancy.getCompanyAddressId());
    }
}
