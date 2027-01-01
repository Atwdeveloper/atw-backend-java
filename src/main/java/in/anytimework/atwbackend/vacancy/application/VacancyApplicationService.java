package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.vacancy.application.lookup.ShiftCalendar;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Activates {@code vacancy_application}'s previously-inert Phase 2 scaffolding (see
 * {@link VacancyApplication}'s own class Javadoc): direct-assigning a worker to a {@code PUBLISHED}
 * vacancy, and removing an already-assigned worker (company/admin-initiated, independent of attendance).
 * Authorization ({@code vacancy_application.view/assign/remove}) is left entirely to the admin
 * controller, mirroring {@code VacancyService}'s own precedent of never checking permissions in the
 * service layer.
 *
 * <p><strong>Concurrency - the same pessimistic-lock discipline as {@code VacancyService}.</strong> Both
 * {@link #directAssign} and {@link #removeWorker} mutate {@code vacancy.headcountFilled}, so both read
 * the PARENT {@code vacancy} row through {@link VacancyRepository#findByIdForUpdate} FIRST, before ever
 * touching a {@code vacancy_application} row, and hold that lock for the rest of the transaction. Two
 * concurrent direct-assigns against the SAME vacancy therefore serialize on that one lock - the second
 * to acquire it re-reads a fresh {@code headcountFilled} and correctly sees the first's increment, so a
 * vacancy can never be overfilled by a genuine race. The same lock also serializes a direct-assign racing
 * a removal against the same vacancy, and two concurrent removals of two DIFFERENT workers on the same
 * vacancy (both need the one vacancy-row lock to decrement {@code headcountFilled} safely).</p>
 *
 * <p><strong>Auto-refill - the TRIGGER-DETECTION half only, from this phase.</strong> {@link #removeWorker}
 * decrements {@code vacancy.headcountFilled} and, from this phase on, also calls
 * {@link VacancyRefillSignalService#triggerIfEligible} right after - it does NOT itself search for, queue,
 * or notify a replacement worker (that candidate-outreach/matching engine does not exist in this codebase
 * at all and is explicitly out of scope - see {@link VacancyRefillSignalService}'s own class Javadoc for
 * the full "detect/expose, defer the downstream action" reasoning). {@link #directAssign} calls
 * {@link VacancyRefillSignalService#closeOpenSignal} on every successful assignment - "the slot was
 * refilled" per the governing spec.</p>
 */
@Service
public class VacancyApplicationService {

    private final VacancyApplicationRepository applications;
    private final VacancyRepository vacancies;
    private final WorkerLookupService workerLookup;
    private final AdminActorLookupService adminActorLookup;
    private final VacancyRefillSignalService refillSignalService;
    private final VacancyWorkingDays workingDays;
    private final WorkerBookings workerBookings;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public VacancyApplicationService(VacancyApplicationRepository applications, VacancyRepository vacancies,
                                     WorkerLookupService workerLookup, AdminActorLookupService adminActorLookup,
                                     VacancyRefillSignalService refillSignalService, VacancyWorkingDays workingDays,
                                     WorkerBookings workerBookings, ApplicationEventPublisher events, Clock clock) {
        this.applications = applications;
        this.vacancies = vacancies;
        this.workerLookup = workerLookup;
        this.adminActorLookup = adminActorLookup;
        this.refillSignalService = refillSignalService;
        this.workingDays = workingDays;
        this.workerBookings = workerBookings;
        this.events = events;
        this.clock = clock;
    }

    /**
     * An admin directly placing a worker into a {@code PUBLISHED} vacancy - arrives already-decided
     * ({@link VacancyApplicationStatus#ACCEPTED}, {@code ApplicationSource.ADMIN_ASSIGNED}), never a
     * pending request. Validates, in order:
     * <ol>
     *   <li>The vacancy exists and is currently {@link VacancyStatus#PUBLISHED} - otherwise
     *       {@link BusinessRuleException}.</li>
     *   <li>{@code headcountFilled < headcountRequired} (an open slot exists) - otherwise
     *       {@link BusinessRuleException}.</li>
     *   <li>The worker exists and is currently ACTIVE ({@link WorkerLookupService#isActive}) - otherwise
     *       {@link ValidationException}.</li>
     *   <li>The worker is not ALREADY actively assigned to this same vacancy - otherwise
     *       {@link BusinessRuleException} (a clean, deliberate check ahead of
     *       {@code uq_vacancy_application_vacancy_worker_accepted}, rather than letting a concurrent
     *       duplicate attempt fail as a raw database constraint violation).</li>
     *   <li>A worker assigned now has a working day left (plan §18 AO-Q4, {@link #requireWorkingDayLeft}; week-offs and
     *       festivals are days off, BC-8) - otherwise {@link BusinessRuleException}.</li>
     *   <li>The worker has no active booking on another vacancy sharing a day with this one (plan §18 BC-7,
     *       {@link WorkerBookings}), checked under the worker's booking lock - otherwise {@link BusinessRuleException}.</li>
     * </ol>
     * On success: increments {@code headcountFilled}, and - only the very first time this vacancy ever
     * gets an accepted application - calls {@link Vacancy#markFirstApplicant}. Both the new application
     * row and the vacancy's counter are written in the same transaction, under the vacancy-row lock
     * acquired at the very start (see this class's own Javadoc on concurrency).
     */
    @Transactional
    public VacancyApplicationView directAssign(UUID vacancyId, UUID workerId, UUID adminActorId) {
        Vacancy vacancy = findVacancyForUpdateOrThrow(vacancyId);
        if (vacancy.getStatus() != VacancyStatus.PUBLISHED) {
            throw new BusinessRuleException(
                    "Only a PUBLISHED vacancy can have a worker directly assigned (current status: " + vacancy.getStatus() + ").");
        }
        if (vacancy.getHeadcountFilled() >= vacancy.getHeadcountRequired()) {
            throw new BusinessRuleException("This vacancy has no open slots (headcountFilled already equals "
                    + "headcountRequired: " + vacancy.getHeadcountRequired() + ").");
        }
        if (!workerLookup.isActive(workerId)) {
            throw new ValidationException("Unknown or inactive worker.");
        }
        if (applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED).isPresent()) {
            throw new BusinessRuleException("This worker is already actively assigned to this vacancy.");
        }

        Instant now = clock.instant();
        LocalDate firstWorkingDay = requireWorkingDayLeft(vacancy, now);
        workerBookings.lock(List.of(workerId));
        workerBookings.overlapElsewhere(workerId, vacancyId, firstWorkingDay, vacancy.getEndDate()).ifPresent(other -> {
            throw new BusinessRuleException("This worker is already booked on vacancy " + other.vacancyCode() + " from "
                    + other.from() + " to " + other.to() + ", which shares days with this vacancy (from " + firstWorkingDay
                    + " to " + vacancy.getEndDate() + "). A worker can have only one booking on any day: end the other "
                    + "booking first, or choose another worker.");
        });
        VacancyApplication application = applications.save(new VacancyApplication(vacancyId, workerId, adminActorId, now));

        boolean isFirstEverAcceptedApplication = vacancy.getFirstApplicantAt() == null;
        vacancy.incrementHeadcountFilled();
        if (isFirstEverAcceptedApplication) {
            vacancy.markFirstApplicant(now);
        }
        vacancies.save(vacancy);
        refillSignalService.closeOpenSignal(vacancyId);

        return toView(application);
    }

    /**
     * Refuses a direct assign that would leave the worker no working day (plan §18 AO-Q4). Their day 1 is the first
     * shift whose check-in window is still open at {@code acceptedAt} ({@link ShiftCalendar#firstEmployedDay}: today's,
     * the next day's once today's shift has ended, or the vacancy's start date when that is later); {@code acceptedAt}
     * is the instant saved as the application's {@code respondedAt}, so the check and the assignment agree. The first
     * working day from day 1 (week-offs and festivals skipped, plan §18 BC-8) must not be after the vacancy's end date:
     * otherwise the assignment would take a slot while no day of it could ever be worked or paid. Runs under the
     * vacancy-row lock {@link #directAssign} holds.
     *
     * @return the first day the worker could work here: day 1, or the first day after it that is neither a week-off
     *         nor a festival (the start of this booking in the one-booking-per-day check, BC-7)
     */
    private LocalDate requireWorkingDayLeft(Vacancy vacancy, Instant acceptedAt) {
        LocalDate dayOne = ShiftCalendar.firstEmployedDay(acceptedAt, vacancy.getStartDate(), vacancy.getShiftStartTime(),
                vacancy.getShiftEndTime(), clock.getZone());
        LocalDate firstAfterWeekOffs = ShiftCalendar.firstWorkingDayOnOrAfter(dayOne,
                VacancyService.toWeekOffDaySet(vacancy.getWeekOffDays()));
        if (firstAfterWeekOffs == null) {
            throw new BusinessRuleException("This vacancy has no working day: every day of the week is a week-off.");
        }
        if (firstAfterWeekOffs.isAfter(vacancy.getEndDate())) {
            throw new BusinessRuleException("This vacancy has no working day left: a worker assigned now could first work on "
                    + firstAfterWeekOffs + ", after its end date (" + vacancy.getEndDate()
                    + "). Extend the vacancy's end date first.");
        }
        LocalDate firstWorkingDay = workingDays.firstWorkingDay(vacancy, dayOne, vacancy.getEndDate());
        if (firstWorkingDay == null) {
            throw new BusinessRuleException("This vacancy has no working day left: every working day from " + dayOne
                    + " to its end date (" + vacancy.getEndDate() + ") is a festival. Extend the vacancy's end date "
                    + "first.");
        }
        return firstWorkingDay;
    }

    /**
     * Ends a worker's currently-active assignment on this vacancy - company/admin-initiated, independent
     * of attendance (the attendance-driven endings, {@link AssignmentEndedReason#AUTO_EXIT_ABSENCE}/
     * {@link AssignmentEndedReason#DAY1_NO_SHOW}, are the attendance close-out's, through
     * {@code VacancyAssignmentLookupServiceImpl#endAssignment} - see that enum's own Javadoc). Finds the currently-active row ({@code status = ACCEPTED},
     * {@code assignmentEndedAt} still null) for this exact (vacancy, worker) pair -
     * {@link BusinessRuleException} if none exists (404-shaped in spirit, but this codebase's convention
     * is that "no row matches this business state" throws {@code BusinessRuleException}, the same choice
     * {@code VacancyService.publish}'s own preconditions make, since the vacancy/worker THEMSELVES were
     * already confirmed to exist by this point).
     *
     * <p>{@code exitRating} is REQUIRED (1-5, range enforced by Bean Validation on the request DTO and,
     * as a backstop, the database CHECK) unless {@code companyCaused} is true, in which case it is
     * genuinely optional (may be supplied or omitted) - mirrors the governing spec's own "no rating
     * impact, no exit-rating required in that specific case" wording for a removal caused by the company
     * itself (e.g. suspension), not the worker's fault. {@code reason} follows the identical
     * required-unless-{@code companyCaused} rule. Decrements {@code vacancy.headcountFilled} - see this
     * class's own Javadoc for why no auto-refill search happens here.</p>
     *
     * <p>Its last step publishes {@link VacancyAssignmentEndedEvent} (plan §18 AO-Q3) with the same instant it records as
     * {@code assignment_ended_at}; the attendance module flags the worker's open day as a forgotten check-out once this
     * transaction commits. A refused removal publishes nothing.</p>
     */
    @Transactional
    public VacancyApplicationView removeWorker(UUID vacancyId, UUID workerId, WorkerRemovalReason reason,
                                               Integer exitRating, boolean companyCaused, UUID adminActorId) {
        Vacancy vacancy = findVacancyForUpdateOrThrow(vacancyId);
        VacancyApplication application = applications
                .findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)
                .orElseThrow(() -> new BusinessRuleException("This worker has no currently-active assignment on this vacancy."));

        if (!companyCaused) {
            if (reason == null) {
                throw new ValidationException("'removalReason' is required unless this removal is companyCaused.");
            }
            if (exitRating == null) {
                throw new ValidationException("'exitRating' is required unless this removal is companyCaused.");
            }
        }

        Instant endedAt = clock.instant();
        application.recordCompanyRemoval(endedAt, reason, exitRating, companyCaused, adminActorId);
        applications.save(application);

        vacancy.decrementHeadcountFilled();
        vacancies.save(vacancy);
        refillSignalService.triggerIfEligible(vacancy, AssignmentEndedReason.COMPANY_REMOVAL);
        events.publishEvent(new VacancyAssignmentEndedEvent(application.getId(), AssignmentEndedReason.COMPANY_REMOVAL, endedAt));

        return toView(application);
    }

    /**
     * Every application/assignment ever recorded against one vacancy - admin visibility, not filtered to
     * only currently-active rows. {@link ResourceNotFoundException} if the vacancy itself doesn't exist,
     * mirroring {@code VacancyService.listStatusHistory}'s identical precedent.
     */
    @Transactional(readOnly = true)
    public PageResponse<VacancyApplicationView> listApplications(UUID vacancyId, Pageable pageable) {
        if (!vacancies.existsById(vacancyId)) {
            throw new ResourceNotFoundException("Vacancy not found");
        }
        Page<VacancyApplication> page = applications.findByVacancyId(vacancyId, pageable);
        Map<UUID, WorkerSummary> workers = resolveWorkers(page.getContent().stream().map(VacancyApplication::getWorkerId).toList());
        Map<UUID, String> adminNames = resolveAdminNames(page.getContent());
        return PageResponse.from(page.map(a -> toView(a, workers, adminNames)));
    }

    private Vacancy findVacancyForUpdateOrThrow(UUID vacancyId) {
        return vacancies.findByIdForUpdate(vacancyId).orElseThrow(() -> new ResourceNotFoundException("Vacancy not found"));
    }

    /** Single-record path (directAssign/removeWorker) - resolves its own worker/admin names; mirrors {@code VacancyService.toView(Vacancy)}'s identical single-record convenience overload. */
    private VacancyApplicationView toView(VacancyApplication application) {
        Map<UUID, WorkerSummary> workers = resolveWorkers(List.of(application.getWorkerId()));
        Map<UUID, String> adminNames = resolveAdminNames(List.of(application));
        return toView(application, workers, adminNames);
    }

    private static VacancyApplicationView toView(VacancyApplication application, Map<UUID, WorkerSummary> workers,
                                                 Map<UUID, String> adminNames) {
        WorkerSummary worker = workers.get(application.getWorkerId());
        ActorRef assignedBy = ActorRefs.fromAdminId(application.getAssignedByAdminId(), adminNames);
        ActorRef assignmentEndedBy = application.getAssignmentEndedAt() == null
                ? null : ActorRefs.fromAdminId(application.getAssignmentEndedByAdminId(), adminNames);
        return new VacancyApplicationView(
                application.getId(),
                application.getVacancyId(),
                application.getWorkerId(),
                worker != null ? worker.workerCode() : "Unknown worker",
                worker != null ? worker.fullName() : "Unknown worker",
                application.getStatus(),
                application.getSource(),
                assignedBy,
                application.getRespondedAt(),
                application.getAssignmentEndedAt(),
                application.getAssignmentEndedReason(),
                assignmentEndedBy,
                application.getRemovalReason(),
                application.getExitRating(),
                application.isCompanyCaused(),
                application.getCreatedAt());
    }

    /**
     * Batch-resolves every distinct worker id actually present in one {@link WorkerLookupService#getAll}
     * call, never one per row - deliberately NOT a loop calling {@link WorkerLookupService#get} per id
     * inside a try/catch: that was this method's shape until a worker soft-deleted after applying
     * (reachable in practice, not just hypothetically) surfaced that {@code get}'s
     * {@code ResourceNotFoundException}, thrown from {@code WorkerLookupServiceImpl}'s own
     * {@code @Transactional} boundary, marks THIS method's ambient read transaction rollback-only the
     * instant it propagates out of that bean - even though the exception looked fully handled here, the
     * shared transaction was already poisoned and the whole page failed with
     * {@code UnexpectedRollbackException} at commit (same failure {@code VacancyService.resolveCompanyNames}
     * hit from the identical pattern, fixed alongside this). {@code getAll} simply omits an id that
     * doesn't resolve, so a worker later soft-deleted still can't fail the whole page, without ever
     * throwing in the first place.
     */
    private Map<UUID, WorkerSummary> resolveWorkers(List<UUID> workerIds) {
        return workerLookup.getAll(workerIds.stream().distinct().toList());
    }

    /** Batches every {@code assignedByAdminId}/{@code assignmentEndedByAdminId} across the given rows into one {@code AdminActorLookupService.findNames} call, never one per row - same page-level batching discipline as {@code VacancyService.listStatusHistory}. */
    private Map<UUID, String> resolveAdminNames(List<VacancyApplication> rows) {
        Set<UUID> adminIds = rows.stream()
                .flatMap(a -> Stream.of(a.getAssignedByAdminId(), a.getAssignmentEndedByAdminId()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return adminActorLookup.findNames(adminIds);
    }
}
