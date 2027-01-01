package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * One booking per worker per day (2 Jan 2027 hardening, plan §18 BC-7, closing AR-22): a worker's active bookings never
 * share a day. A booking's days run from its day 1 ({@link VacancyAssignmentSummary#firstEmployedDay}) to its vacancy's
 * end date; shift hours don't matter, so two part-time shifts on one day are refused too.
 *
 * <p><strong>The worker lock.</strong> Two admins booking one worker onto two vacancies at the same moment hold two
 * different vacancy row locks, so the vacancy lock alone can't stop both bookings. Every writer that can create an
 * overlap (a direct assign, an end-date extension) takes this lock for each worker concerned, after its vacancy row lock
 * and before it checks: {@code pg_advisory_xact_lock}, held until the transaction ends. Workers are locked in id order,
 * so an extension locking many workers never deadlocks with another. Nothing else is locked while it is held.</p>
 */
@Component
class WorkerBookings {

    /** Keeps this lock's keys apart from every other advisory lock's ("BOOKING" in ASCII). */
    static final long BOOKING_LOCK_SALT = 0x424F4F4B494E47L;

    private final VacancyApplicationRepository applications;
    private final VacancyRepository vacancies;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final Clock clock;

    WorkerBookings(VacancyApplicationRepository applications, VacancyRepository vacancies,
                   VacancyAssignmentLookupService assignmentLookup, Clock clock) {
        this.applications = applications;
        this.vacancies = vacancies;
        this.assignmentLookup = assignmentLookup;
        this.clock = clock;
    }

    /** Takes the booking lock of each worker, in id order; call it inside a transaction, after the vacancy row lock. */
    void lock(Collection<UUID> workerIds) {
        workerIds.stream().distinct().sorted().forEach(workerId -> applications.lockWorkerBookings(lockKey(workerId)));
    }

    static long lockKey(UUID workerId) {
        return (workerId.getMostSignificantBits() ^ workerId.getLeastSignificantBits()) ^ BOOKING_LOCK_SALT;
    }

    /**
     * The worker's active booking on another vacancy that shares a day with {@code from} to {@code to}, if any. A booking
     * whose day 1 falls after its vacancy's end date books no day, so it never overlaps.
     */
    Optional<Overlap> overlapElsewhere(UUID workerId, UUID thisVacancyId, LocalDate from, LocalDate to) {
        List<UUID> applicationIds = assignmentLookup.applicationIdsForWorker(workerId);
        if (applicationIds.isEmpty() || from.isAfter(to)) {
            return Optional.empty();
        }
        Map<UUID, VacancyAssignmentSummary> summaries = assignmentLookup.getAll(applicationIds);
        for (VacancyAssignmentSummary other : summaries.values()) {
            if (!other.active() || other.vacancyId().equals(thisVacancyId)) {
                continue;
            }
            LocalDate otherStart = other.firstEmployedDay(clock.getZone());
            LocalDate otherEnd = other.vacancyEndDate();
            if (otherStart.isAfter(otherEnd)) {
                continue; // accepted after that vacancy's last shift ended: it books no day
            }
            if (!from.isAfter(otherEnd) && !otherStart.isAfter(to)) {
                String code = vacancies.findById(other.vacancyId()).map(Vacancy::getVacancyCode).orElse("?");
                return Optional.of(new Overlap(other.vacancyId(), code, otherStart, otherEnd));
            }
        }
        return Optional.empty();
    }

    /** Another booking of the worker: its vacancy and the days it books. */
    record Overlap(UUID vacancyId, String vacancyCode, LocalDate from, LocalDate to) {
    }
}
