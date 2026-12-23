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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Implements both {@link VacancyAssignmentLookupService} (reads) and {@link VacancyAssignmentEndingService}
 * (the writes: {@code endAssignment} and, from payroll redesign step 1f, {@code markPayrollSettled}) in a single
 * class - both need the identical pair of repositories, so one impl avoids duplicating that wiring. The class is
 * read-only by default; each write method declares its own read-write {@code @Transactional}. Package-private, same
 * visibility convention as every other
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
    private final ApplicationEventPublisher events;
    private final Clock clock;

    VacancyAssignmentLookupServiceImpl(VacancyApplicationRepository applications, VacancyRepository vacancies,
                                       VacancyRefillSignalService refillSignalService, ApplicationEventPublisher events,
                                       Clock clock) {
        this.applications = applications;
        this.vacancies = vacancies;
        this.refillSignalService = refillSignalService;
        this.events = events;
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
    public boolean isActive(UUID vacancyApplicationId) {
        return applications.existsByIdAndStatusAndAssignmentEndedAtIsNull(vacancyApplicationId, VacancyApplicationStatus.ACCEPTED);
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

    @Override
    public List<UUID> findAssignmentIdsToSweep() {
        return applications.findIdsToSweep();
    }

    /**
     * Sets the "payroll settled" marker on a finished assignment - see the interface Javadoc for the rule.
     *
     * <p><strong>Concurrency.</strong> Locks the PARENT vacancy row first ({@link VacancyRepository#findByIdForUpdate}),
     * the same order as every other writer in this module (vacancy row, then application row - see
     * {@code VacancyApplicationService}'s class Javadoc), so it never deadlocks with them. The lock serializes this with
     * {@code VacancyService.update} extending the vacancy's end date (update holds the same lock until it commits): an
     * extension that commits first is read here with its new end date (today or later makes the assignment unfinished
     * again, and this refuses), and an extension that commits after this clears the marker again. Without the lock,
     * this could read the old end date and settle the assignment just after the extension cleared it, and the added
     * days would never be credited. The application's vacancy id is read as a plain value first, so the application
     * row itself is loaded only after the lock is held, never as a copy read before it.</p>
     *
     * <p>Known limit (rare): this method cannot know which end date the caller walked to. If an extension moves an
     * end date that has passed to a later date that has ALSO passed, while the sweep is between reading the
     * assignment and calling this, the assignment still counts as finished and is settled without the added days.</p>
     */
    @Override
    @Transactional
    public boolean markPayrollSettled(UUID vacancyApplicationId, LocalDate walkedThroughVacancyEndDate) {
        UUID vacancyId = applications.findVacancyIdById(vacancyApplicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy application not found"));
        Vacancy vacancy = vacancies.findByIdForUpdate(vacancyId)
                .orElseThrow(() -> new IllegalStateException(
                        "VacancyApplication " + vacancyApplicationId + " references a missing Vacancy " + vacancyId));
        VacancyApplication application = applications.findById(vacancyApplicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy application not found"));

        if (application.getStatus() != VacancyApplicationStatus.ACCEPTED) {
            throw new IllegalStateException("Vacancy application " + vacancyApplicationId + " is not an accepted assignment "
                    + "(status " + application.getStatus() + "), so it has no payroll to settle.");
        }
        if (!Objects.equals(vacancy.getEndDate(), walkedThroughVacancyEndDate)) {
            return false; // the end date changed while the sweep walked: it walks to the new one next time
        }
        LocalDate today = LocalDate.now(clock);
        boolean finished = application.getAssignmentEndedAt() != null || vacancy.getEndDate().isBefore(today);
        if (!finished) {
            throw new IllegalStateException("Assignment " + vacancyApplicationId + " is not finished yet: it has not ended "
                    + "and its vacancy runs until " + vacancy.getEndDate() + " (today is " + today + "). Payroll can only be "
                    + "settled once the assignment has ended or its vacancy's end date has passed.");
        }
        if (application.getPayrollSettledAt() != null) {
            return true; // already settled: a repeat call changes nothing
        }

        application.markPayrollSettled(clock.instant());
        applications.save(application);
        return true;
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
     *
     * <p>Its last step publishes {@link VacancyAssignmentEndedEvent} (plan §18 AO-Q3) with the same instant it records as
     * {@code assignment_ended_at}; the attendance module flags the assignment's open day as a forgotten check-out once
     * the caller's transaction commits. A refused ending (no active assignment) publishes nothing.</p>
     */
    @Override
    @Transactional
    public void endAssignment(UUID vacancyId, UUID workerId, AssignmentEndedReason reason) {
        Vacancy vacancy = vacancies.findByIdForUpdate(vacancyId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy not found"));
        VacancyApplication application = applications
                .findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)
                .orElseThrow(() -> new BusinessRuleException("This worker has no currently-active assignment on this vacancy."));

        Instant endedAt = clock.instant();
        application.recordAttendanceDrivenEnd(endedAt, reason);
        applications.save(application);

        vacancy.decrementHeadcountFilled();
        vacancies.save(vacancy);
        refillSignalService.triggerIfEligible(vacancy, reason);
        events.publishEvent(new VacancyAssignmentEndedEvent(application.getId(), reason, endedAt));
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
                vacancy.getShiftEndTime(), weekOffDays, vacancy.getPayRate(),
                vacancy.isOvertimeAllowed(), vacancy.getPayoutFrequency(), vacancy.getTrialPeriodDays(), vacancy.getTrialPeriodHours(),
                vacancy.isTrialPeriodPaid(), vacancy.isAutoRefillEnabled(), vacancy.getEndDate(), vacancy.getDesignationId(),
                vacancy.getCompanyAddressId(), vacancy.getStartDate(), application.getAssignmentEndedAt(),
                application.getAssignmentEndedReason(), vacancy.getLunchDurationMinutes(), vacancy.isLunchPaid(),
                application.getPayrollSettledAt());
    }
}
