package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyAttendanceAssignmentRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Implements both {@link VacancyScheduleLookup} (reads) and {@link VacancyAssignmentEndingService}
 * (the one write) in a single class - both need the identical pair of repositories, so one impl avoids
 * duplicating that wiring (same reasoning {@code VacancyApplicationLookupServiceImpl} would give for its
 * own, separate set of methods). Package-private, same visibility convention as every other
 * {@code *LookupServiceImpl} in this codebase.
 */
@Service
class VacancyScheduleLookupServiceImpl implements VacancyScheduleLookup, VacancyAssignmentEndingService {

    private final VacancyAttendanceAssignmentRepository applications;
    private final VacancyRepository vacancies;
    private final Clock clock;

    VacancyScheduleLookupServiceImpl(VacancyAttendanceAssignmentRepository applications, VacancyRepository vacancies, Clock clock) {
        this.applications = applications;
        this.vacancies = vacancies;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public VacancyScheduleSummary get(UUID vacancyApplicationId) {
        VacancyApplication application = applications.findById(vacancyApplicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy application not found"));
        // Same module, plain findById - not a cross-module reach (vacancy.domain is this interface's own
        // module's internals). A missing Vacancy for an existing application's own vacancyId would be a
        // referential-integrity bug (the DB foreign key makes it structurally impossible), so this is
        // deliberately an IllegalStateException, never a caller-facing 404 - mirrors
        // VacancyApplicationLookupServiceImpl.get's identical precedent.
        Vacancy vacancy = vacancies.findById(application.getVacancyId())
                .orElseThrow(() -> new IllegalStateException(
                        "VacancyApplication " + vacancyApplicationId + " references a missing Vacancy " + application.getVacancyId()));
        return toSummary(application, vacancy);
    }

    @Override
    @Transactional(readOnly = true)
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
    }

    private static VacancyScheduleSummary toSummary(VacancyApplication application, Vacancy vacancy) {
        boolean active = application.getStatus() == VacancyApplicationStatus.ACCEPTED && application.getAssignmentEndedAt() == null;
        Instant startedAt = application.getRespondedAt() != null ? application.getRespondedAt() : application.getCreatedAt();
        Set<DayOfWeek> weekOffDays = EnumSet.noneOf(DayOfWeek.class);
        for (String day : vacancy.getWeekOffDays()) {
            weekOffDays.add(DayOfWeek.valueOf(day));
        }
        return new VacancyScheduleSummary(application.getId(), application.getVacancyId(), application.getWorkerId(),
                vacancy.getCompanyId(), active, startedAt, vacancy.getVacancyType(), vacancy.getShiftStartTime(),
                vacancy.getShiftEndTime(), weekOffDays, vacancy.isOvertimeAllowed(), vacancy.getOvertimeMinimumHours(),
                vacancy.getTrialPeriodDays(), vacancy.getTrialPeriodHours(), vacancy.getEndDate());
    }
}
