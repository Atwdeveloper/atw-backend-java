package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.vacancy.application.lookup.ShiftCalendar;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyExpiryService;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistory;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The nightly expiry (2 Jan 2027 hardening, plan §18 BC-5); see {@link VacancyExpiryService} for the rule.
 *
 * <p><strong>Concurrency.</strong> Each vacancy is expired in its own transaction under its row lock
 * ({@link VacancyRepository#findByIdForUpdate}), the lock every vacancy writer takes first, so it never races an
 * update, a direct assign, a removal, a cancel or the payroll walk's settle on the same vacancy. Under the lock it
 * checks again that the vacancy is still due (an extension after the list was read keeps it running), and that the
 * payroll walk has settled every active booking: the walk runs the attendance close-out first, which visits only
 * active bookings, so ending one earlier would lose its last absences or its day-1 no-show. The bookings' endings
 * publish {@link VacancyAssignmentEndedEvent}, delivered after the commit: attendance flags any open day
 * (there is none, the last check-out has closed) and releases a Salary worker's Pending pay (the exit rule, BC-6).</p>
 */
@Service
class VacancyExpiryServiceImpl implements VacancyExpiryService {

    private static final Logger log = LoggerFactory.getLogger(VacancyExpiryServiceImpl.class);

    private final VacancyRepository vacancies;
    private final VacancyApplicationRepository applications;
    private final VacancyStatusHistoryRepository statusHistory;
    private final VacancyRefillSignalService refillSignals;
    private final PayrollSettingLookup settings;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;

    VacancyExpiryServiceImpl(VacancyRepository vacancies, VacancyApplicationRepository applications,
                             VacancyStatusHistoryRepository statusHistory, VacancyRefillSignalService refillSignals,
                             PayrollSettingLookup settings, ApplicationEventPublisher events,
                             PlatformTransactionManager transactionManager, Clock clock) {
        this.vacancies = vacancies;
        this.applications = applications;
        this.statusHistory = statusHistory;
        this.refillSignals = refillSignals;
        this.settings = settings;
        this.events = events;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public ExpiryRun expireDue() {
        Instant now = clock.instant();
        return expireAll(vacancies.findIdsToExpire(LocalDate.ofInstant(now, clock.getZone())), now);
    }

    /**
     * Expires the given vacancies at {@code now}, each in its own transaction; one that fails is logged and the others
     * go on. Package-private so a test can run it on its own vacancies only.
     *
     * @throws IllegalStateException after the others, when a vacancy failed
     */
    ExpiryRun expireAll(List<UUID> vacancyIds, Instant now) {
        int expired = 0;
        int bookingsEnded = 0;
        int waiting = 0;
        List<UUID> failed = new ArrayList<>();
        for (UUID vacancyId : vacancyIds) {
            try {
                Outcome outcome = transactions.execute(status -> expire(vacancyId, now));
                if (outcome == null) {
                    continue;
                }
                expired += outcome.expired() ? 1 : 0;
                bookingsEnded += outcome.bookingsEnded();
                waiting += outcome.waiting() ? 1 : 0;
            } catch (RuntimeException e) {
                log.error("Could not expire vacancy {}; the next run tries again", vacancyId, e);
                failed.add(vacancyId);
            }
        }
        if (!failed.isEmpty()) {
            throw new IllegalStateException(failed.size() + " vacancy(ies) could not be expired (first: " + failed.getFirst()
                    + "); " + expired + " expired, " + bookingsEnded + " booking(s) ended");
        }
        return new ExpiryRun(expired, bookingsEnded, waiting);
    }

    /** One vacancy, under its row lock: expired (or, when cancelled, its bookings ended), waiting, or nothing to do. */
    private Outcome expire(UUID vacancyId, Instant now) {
        Vacancy vacancy = vacancies.findByIdForUpdate(vacancyId).orElse(null);
        if (vacancy == null) {
            return Outcome.NOTHING;
        }
        boolean published = vacancy.getStatus() == VacancyStatus.PUBLISHED;
        if (!published && vacancy.getStatus() != VacancyStatus.CANCELLED) {
            return Outcome.NOTHING;
        }
        if (!vacancy.getEndDate().isBefore(LocalDate.ofInstant(now, clock.getZone()))) {
            return Outcome.NOTHING; // extended after the list was read
        }
        if (now.isBefore(lastCheckOutClosesAt(vacancy))) {
            return Outcome.WAITING;
        }
        List<VacancyApplication> active = applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, VacancyApplicationStatus.ACCEPTED);
        if (active.stream().anyMatch(application -> application.getPayrollSettledAt() == null)) {
            // The payroll walk hasn't finished with a booking yet (its close-out still has to record a last absence or
            // a day-1 no-show, a day waits for attendance, or the walk failed tonight). An ended booking is never
            // closed out again, so it stays active until the walk settles it.
            return Outcome.WAITING;
        }

        AssignmentEndedReason reason = published ? AssignmentEndedReason.VACANCY_ENDED
                : AssignmentEndedReason.VACANCY_CANCELLED;
        for (VacancyApplication application : active) {
            application.recordVacancyEnd(now, reason);
            vacancy.decrementHeadcountFilled();
        }
        applications.saveAll(active);
        if (published) {
            vacancy.expire();
            statusHistory.save(new VacancyStatusHistory(vacancyId, VacancyStatus.PUBLISHED, VacancyStatus.EXPIRED,
                    "Ran to its end date (" + vacancy.getEndDate() + "); its last check-out has closed and payroll has "
                            + "settled every booking.", null,
                    null));
        }
        vacancies.save(vacancy);
        refillSignals.closeOpenSignal(vacancyId);
        for (VacancyApplication application : active) {
            events.publishEvent(new VacancyAssignmentEndedEvent(application.getId(), reason, now));
        }
        return new Outcome(published, active.size(), false);
    }

    /**
     * When the last shift's check-out closes: the end date's shift end plus the check-out window
     * ({@link PayrollIngestionRequest.Shift#checkOutWindow}, the one rule attendance closes check-outs by), with the
     * forgotten check-out cut-off in force on the end date and the earliest check-in of the next date. The end date's
     * shift is used even when it is a week-off: at worst the vacancy expires one night later.
     */
    Instant lastCheckOutClosesAt(Vacancy vacancy) {
        LocalDate lastDay = vacancy.getEndDate();
        LocalTime start = vacancy.getShiftStartTime();
        LocalTime end = vacancy.getShiftEndTime();
        int cutOffHours = settings.getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, lastDay).intValue();
        int nextEarliestCheckInHours = settings.getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, lastDay.plusDays(1))
                .intValue();
        return ShiftCalendar.shiftEnd(lastDay, start, end).atZone(clock.getZone()).toInstant()
                .plus(PayrollIngestionRequest.Shift.checkOutWindow(start, end, cutOffHours, nextEarliestCheckInHours));
    }

    private record Outcome(boolean expired, int bookingsEnded, boolean waiting) {
        static final Outcome NOTHING = new Outcome(false, 0, false);
        static final Outcome WAITING = new Outcome(false, 0, true);
    }
}
