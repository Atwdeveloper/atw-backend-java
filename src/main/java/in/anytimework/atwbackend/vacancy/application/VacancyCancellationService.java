package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.CancellationAction;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationCompensationService;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationQuote;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationQuoteRequest;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationRecord;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationRecordRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.vacancy.application.lookup.LeaveOnDayLookup;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyDaysRemovedEvent;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistory;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistoryRepository;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Cancel or shorten a published vacancy for the company (payroll redesign step 2h, plan §4.7, §18 BB). There is no
 * company portal yet, so an admin does it on the company's behalf: first a preview (nothing saved), then a confirm with
 * who at the company asked, when and how. Payroll works out and records the Cancellation Compensation
 * ({@link CancellationCompensationService}); this class decides the dates and who is booked.
 *
 * <p><b>Which days go.</b> A day whose check-in has opened (the shift start minus the "Earliest check-in" setting in
 * force on that day, as attendance opens it) is kept: workers already on their way finish it and are paid normal
 * wages. So a cancel keeps every started day and ends the vacancy after the last one (its end date moves there; it is
 * marked CANCELLED at once, so nobody new joins); after that day the payroll sweep credits and settles the workers'
 * pay as for any vacancy that reached its end date (their bookings keep no end reason: {@code VACANCY_ENDED} isn't
 * wired yet). A cancel before the vacancy's first day keeps none: every booking ends now ({@code VACANCY_CANCELLED}).
 * A shorten moves the end date earlier, never before the last started day. Known limit: check-in takes no vacancy
 * lock, so a check-in in the very second a window opens, while a confirm is committing, can still land on a removed
 * day; that day is past the end date and is not paid.</p>
 *
 * <p><b>The charge.</b> Only the first removed working day (week-offs skipped) is charged, at the window's % for the
 * hours left before its shift start, for each worker still booked that day; a worker on approved leave that day is
 * left out. A worker whose booking already ended (an auto-exit, a removal) is not booked, so a no-show is never paid
 * for. The confirm works the charge out again under the vacancy's row lock and refuses (409) when it differs from the
 * preview the admin saw (a window edge passed, a worker joined or left, a setting changed); the same {@code requestId}
 * confirms once (a double click answers the first confirm).</p>
 *
 * <p>After the change: the vacancy's open refill signal is closed and {@link VacancyDaysRemovedEvent} is published
 * (attendance gives back Earned Leave drawn for removed days). Permissions are checked by the controller
 * ({@code vacancy.cancel}).</p>
 */
@Service
public class VacancyCancellationService {

    /** {@code vacancy_status_history.reason}'s length. */
    static final int HISTORY_REASON_MAX = 500;

    private final VacancyRepository vacancies;
    private final VacancyApplicationRepository applications;
    private final VacancyStatusHistoryRepository statusHistory;
    private final VacancyRefillSignalService refillSignals;
    private final CancellationCompensationService compensation;
    private final PayrollSettingLookup settings;
    private final VacancyPayTermsService payTerms;
    private final LeaveOnDayLookup leaveOnDay;
    private final WorkerLookupService workerLookup;
    private final ApplicationEventPublisher events;
    private final CurrentAdmin currentAdmin;
    private final Clock clock;

    public VacancyCancellationService(VacancyRepository vacancies, VacancyApplicationRepository applications,
                                      VacancyStatusHistoryRepository statusHistory,
                                      VacancyRefillSignalService refillSignals,
                                      CancellationCompensationService compensation, PayrollSettingLookup settings,
                                      VacancyPayTermsService payTerms, LeaveOnDayLookup leaveOnDay,
                                      WorkerLookupService workerLookup, ApplicationEventPublisher events,
                                      CurrentAdmin currentAdmin, Clock clock) {
        this.vacancies = vacancies;
        this.applications = applications;
        this.statusHistory = statusHistory;
        this.refillSignals = refillSignals;
        this.compensation = compensation;
        this.settings = settings;
        this.payTerms = payTerms;
        this.leaveOnDay = leaveOnDay;
        this.workerLookup = workerLookup;
        this.events = events;
        this.currentAdmin = currentAdmin;
        this.clock = clock;
    }

    /**
     * What a cancel or shorten would do and charge now, saving nothing.
     *
     * @param newEndDate SHORTEN only: the new end date
     * @throws BusinessRuleException a vacancy that isn't published, or a date the rules don't allow (422)
     */
    @Transactional(readOnly = true)
    public VacancyCancellationQuoteView preview(UUID vacancyId, CancellationAction action, LocalDate newEndDate) {
        Vacancy vacancy = vacancies.findById(vacancyId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy not found"));
        Plan plan = plan(vacancy, action, newEndDate, clock.instant());
        return toView(vacancy, plan);
    }

    /**
     * Confirms a cancel or shorten the admin previewed: changes the vacancy and records the charge, in one transaction
     * under the vacancy's row lock. The same {@code requestId} again answers the first confirm and changes nothing.
     *
     * @throws ConflictException     the charge differs from the preview (preview again), or the request id was used
     *                               for another vacancy (409)
     * @throws BusinessRuleException a vacancy that isn't published (any more), or a date the rules don't allow (422)
     */
    @Transactional
    public VacancyCancellationResultView confirm(UUID vacancyId, ConfirmCancellationCommand command) {
        Objects.requireNonNull(command, "command");
        Vacancy vacancy = vacancies.findByIdForUpdate(vacancyId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy not found"));
        CancellationRecord done = compensation.findByRequestId(command.requestId()).orElse(null);
        if (done != null) {
            if (!done.vacancyId().equals(vacancyId)) {
                throw new ConflictException("This requestId was already used to cancel or shorten another vacancy.");
            }
            return toResult(vacancy, done, true);
        }
        Instant now = clock.instant();
        Plan plan = plan(vacancy, command.action(), command.newEndDate(), now);
        if (!plan.fingerprint().equals(command.fingerprint())) {
            throw new ConflictException("The charge has changed since the preview (a window's time passed, a worker "
                    + "joined or left, or a setting changed). Preview again and confirm the new figures.");
        }

        LocalDate oldEndDate = vacancy.getEndDate();
        UUID adminId = currentAdmin.id().orElse(null);
        if (command.action() == CancellationAction.CANCEL) {
            vacancy.cancel();
            statusHistory.save(new VacancyStatusHistory(vacancy.getId(), VacancyStatus.PUBLISHED,
                    VacancyStatus.CANCELLED, historyReason(command.requestedBy()), adminId,
                    currentAdmin.email().orElse(null)));
            if (plan.lastKeptDay() == null) {
                endEveryBooking(vacancy, now);
            } else {
                vacancy.updateEndDate(plan.lastKeptDay());
            }
        } else {
            vacancy.updateEndDate(plan.lastKeptDay());
        }
        vacancies.save(vacancy);
        refillSignals.closeOpenSignal(vacancy.getId());

        CancellationRecord record = compensation.record(new CancellationRecordRequest(command.requestId(),
                plan.facts(), vacancy.getVacancyCode(), command.action(), oldEndDate, plan.lastKeptDay(),
                command.requestedBy().strip(), adminId));
        events.publishEvent(new VacancyDaysRemovedEvent(vacancy.getId(), plan.lastKeptDay(), oldEndDate, now));
        return toResult(vacancy, record, false);
    }

    /** A cancel before the vacancy's first day: every booking ends now, like any other ending (with its event). */
    private void endEveryBooking(Vacancy vacancy, Instant now) {
        List<VacancyApplication> active = applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(
                vacancy.getId(), VacancyApplicationStatus.ACCEPTED);
        for (VacancyApplication application : active) {
            application.recordAttendanceDrivenEnd(now, AssignmentEndedReason.VACANCY_CANCELLED);
            vacancy.decrementHeadcountFilled();
        }
        applications.saveAll(active);
        for (VacancyApplication application : active) {
            events.publishEvent(new VacancyAssignmentEndedEvent(application.getId(),
                    AssignmentEndedReason.VACANCY_CANCELLED, now));
        }
    }

    /** The dates, the booked workers and the charge of a cancel or shorten at {@code now}. */
    private Plan plan(Vacancy vacancy, CancellationAction action, LocalDate newEndDate, Instant now) {
        Objects.requireNonNull(action, "action");
        if (vacancy.getStatus() != VacancyStatus.PUBLISHED) {
            throw new BusinessRuleException(switch (vacancy.getStatus()) {
                case DRAFT -> "A draft vacancy is changed or deleted, not cancelled or shortened.";
                case CANCELLED -> "This vacancy is already cancelled.";
                default -> "This vacancy is " + vacancy.getStatus() + ", so it can't be cancelled or shortened.";
            });
        }
        ZoneId zone = clock.getZone();
        LocalDate today = LocalDate.ofInstant(now, zone);
        LocalDate lastStarted = lastStartedDay(vacancy, now, zone);
        LocalDate start = vacancy.getStartDate();
        LocalDate end = vacancy.getEndDate();

        LocalDate lastKeptDay;
        if (action == CancellationAction.CANCEL) {
            if (newEndDate != null) {
                throw new BusinessRuleException("'newEndDate' is for a shorten only: a cancel keeps the days already "
                        + "started and ends the vacancy after them.");
            }
            lastKeptDay = lastStarted.isBefore(start) ? null : lastStarted;
            if (lastKeptDay != null && !lastKeptDay.isBefore(end)) {
                throw new BusinessRuleException("Every day of this vacancy has started (its last day is " + end
                        + "), so there is nothing left to cancel.");
            }
        } else {
            if (newEndDate == null) {
                throw new BusinessRuleException("'newEndDate' is required to shorten a vacancy.");
            }
            if (!newEndDate.isBefore(end)) {
                throw new BusinessRuleException("'newEndDate' must be before the current end date (" + end + "). To "
                        + "make the vacancy longer, edit its end date.");
            }
            if (newEndDate.isBefore(start)) {
                throw new BusinessRuleException("'newEndDate' is before the vacancy's first day (" + start + "). To "
                        + "end it before it starts, cancel it.");
            }
            if (newEndDate.isBefore(lastStarted)) {
                throw new BusinessRuleException("The days up to " + lastStarted + " have started (check-in opens "
                        + earliestCheckInHours(lastStarted).stripTrailingZeros().toPlainString() + " h before the "
                        + "shift), so the earliest end date is " + lastStarted + ".");
            }
            lastKeptDay = newEndDate;
        }

        LocalDate firstRemoved = firstWorkingDay(vacancy, lastKeptDay == null ? start : lastKeptDay.plusDays(1), end);
        Instant shiftStartsAt = firstRemoved == null ? null
                : firstRemoved.atTime(vacancy.getShiftStartTime()).atZone(zone).toInstant();
        List<VacancyApplication> active = applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(
                vacancy.getId(), VacancyApplicationStatus.ACCEPTED);
        Set<UUID> onLeave = firstRemoved == null || active.isEmpty() ? Set.of()
                : leaveOnDay.onApprovedLeave(active.stream().map(VacancyApplication::getId).toList(), firstRemoved);
        List<CancellationQuoteRequest.BookedWorker> booked = new ArrayList<>();
        if (firstRemoved != null) {
            for (VacancyApplication application : active) {
                if (!onLeave.contains(application.getId())) {
                    booked.add(new CancellationQuoteRequest.BookedWorker(application.getId(),
                            application.getWorkerId()));
                }
            }
        }
        booked.sort(Comparator.comparing(CancellationQuoteRequest.BookedWorker::vacancyApplicationId));
        long paidMinutes = payTerms.paidMinutesPerShift(vacancy.getShiftStartTime(), vacancy.getShiftEndTime(),
                vacancy.getLunchDurationMinutes(), vacancy.isLunchPaid());
        CancellationQuoteRequest facts = new CancellationQuoteRequest(vacancy.getCompanyId(), vacancy.getId(),
                PayStructureType.valueOf(vacancy.getVacancyType().name()), vacancy.getPayRate(), paidMinutes,
                firstRemoved, shiftStartsAt, now, booked, onLeave.size(),
                earliestCheckInHours(firstRemoved != null ? firstRemoved : today));
        CancellationQuote quote = compensation.quote(facts);
        boolean todayKept = lastKeptDay != null && !today.isBefore(start) && !lastKeptDay.isBefore(today)
                && action == CancellationAction.CANCEL;
        return new Plan(action, lastKeptDay, todayKept, facts, quote,
                fingerprint(action, end, lastKeptDay, facts, quote, onLeave));
    }

    /**
     * The latest day whose check-in has opened at {@code now}: tomorrow when its check-in already opened (a shift soon
     * after midnight), else today when today's has, else yesterday ("Earliest check-in" is at most 12 hours). Each
     * day uses the setting in force on that day, as attendance does.
     */
    private LocalDate lastStartedDay(Vacancy vacancy, Instant now, ZoneId zone) {
        LocalDate today = LocalDate.ofInstant(now, zone);
        for (LocalDate day = today.plusDays(1); ; day = day.minusDays(1)) {
            long earliestMinutes = earliestCheckInHours(day).multiply(BigDecimal.valueOf(60)).longValue();
            Instant opens = day.atTime(vacancy.getShiftStartTime()).atZone(zone).toInstant()
                    .minusSeconds(earliestMinutes * 60);
            if (!now.isBefore(opens)) {
                return day;
            }
        }
    }

    /** "Earliest check-in" (hours before the shift) in force on {@code day}. */
    private BigDecimal earliestCheckInHours(LocalDate day) {
        return settings.getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, day);
    }

    /**
     * The status history's reason for a cancel: who asked, cut to the column's 500 characters ({@code requestedBy} may
     * itself be 500; the full text is kept on the Cancellation Compensation record).
     */
    static String historyReason(String requestedBy) {
        String reason = "Cancelled for the company: " + requestedBy.strip();
        return reason.length() <= HISTORY_REASON_MAX ? reason : reason.substring(0, HISTORY_REASON_MAX - 1) + "…";
    }

    /** The first day from {@code from} to {@code to} that isn't one of the vacancy's week-offs; {@code null} if none. */
    private static LocalDate firstWorkingDay(Vacancy vacancy, LocalDate from, LocalDate to) {
        Set<DayOfWeek> weekOffs = new HashSet<>();
        for (String day : vacancy.getWeekOffDays()) {
            weekOffs.add(DayOfWeek.valueOf(day));
        }
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            if (!weekOffs.contains(day.getDayOfWeek())) {
                return day;
            }
        }
        return null;
    }

    /** What the admin saw: every fact the charge depends on, so a confirm on different facts is refused. */
    private static String fingerprint(CancellationAction action, LocalDate end, LocalDate lastKeptDay,
                                      CancellationQuoteRequest facts, CancellationQuote quote, Set<UUID> onLeave) {
        StringBuilder text = new StringBuilder().append(action).append('|').append(end).append('|')
                .append(lastKeptDay).append('|').append(facts.firstRemovedDay()).append('|')
                .append(facts.payRate().toPlainString()).append('|')
                .append(quote.windowPercent().toPlainString()).append('|')
                .append(quote.oneDayWage().toPlainString()).append('|').append(quote.total().toPlainString());
        facts.booked().forEach(b -> text.append("|b:").append(b.vacancyApplicationId()));
        onLeave.stream().sorted().forEach(id -> text.append("|l:").append(id));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private VacancyCancellationQuoteView toView(Vacancy vacancy, Plan plan) {
        CancellationQuote quote = plan.quote();
        CancellationQuoteRequest facts = plan.facts();
        Map<UUID, WorkerSummary> workers = workerLookup.getAll(quote.shares().stream()
                .map(CancellationQuote.Share::workerId).distinct().toList());
        List<VacancyCancellationQuoteView.Share> shares = quote.shares().stream()
                .map(s -> {
                    WorkerSummary w = workers.get(s.workerId());
                    return new VacancyCancellationQuoteView.Share(s.vacancyApplicationId(), s.workerId(),
                            w != null ? w.workerCode() : null, w != null ? w.fullName() : "Unknown worker", s.amount());
                })
                .sorted(Comparator.comparing(VacancyCancellationQuoteView.Share::workerName))
                .toList();
        return new VacancyCancellationQuoteView(vacancy.getId(), vacancy.getVacancyCode(), vacancy.getCompanyId(),
                vacancy.getVacancyType().name(), plan.action().name(), vacancy.getEndDate(), plan.lastKeptDay(),
                plan.action() == CancellationAction.CANCEL ? VacancyStatus.CANCELLED.name()
                        : vacancy.getStatus().name(),
                facts.firstRemovedDay(), facts.shiftStartsAt(), quote.hoursBefore(), quote.windowPercent(),
                vacancy.getPayRate(), quote.oneDayWage(), facts.booked().size(), facts.workersOnLeave(), shares,
                quote.total(), plan.fingerprint(), notes(plan));
    }

    /** Plain lines that explain the preview to the admin. */
    private static List<String> notes(Plan plan) {
        CancellationQuote quote = plan.quote();
        CancellationQuoteRequest facts = plan.facts();
        List<String> notes = new ArrayList<>();
        if (plan.todayKept()) {
            notes.add("Today's check-in has opened, so today is kept: the workers finish today and are paid normal "
                    + "wages.");
        }
        if (plan.action() == CancellationAction.CANCEL && plan.lastKeptDay() == null) {
            notes.add("The vacancy hasn't started, so every booking ends now.");
        }
        if (facts.firstRemovedDay() == null) {
            notes.add("Only week-offs are removed, so there is no charge.");
            return notes;
        }
        notes.add("The day charged is " + facts.firstRemovedDay() + ", the first removed working day; its shift "
                + "starts in " + quote.hoursBefore().toPlainString() + " h, so the window is "
                + quote.windowPercent().stripTrailingZeros().toPlainString() + "%.");
        if (facts.workersOnLeave() > 0) {
            notes.add(facts.workersOnLeave() + " worker(s) on approved leave that day are not charged for.");
        }
        if (facts.booked().isEmpty()) {
            notes.add("Nobody is booked that day, so there is no charge.");
        } else if (quote.total().signum() == 0) {
            notes.add("The window's % is 0, so there is no charge.");
        }
        return notes;
    }

    private static VacancyCancellationResultView toResult(Vacancy vacancy, CancellationRecord record,
                                                          boolean alreadyConfirmed) {
        return new VacancyCancellationResultView(record.id(), record.status(), record.total(), record.workersCharged(),
                record.action().name(), record.lastKeptDay(), vacancy.getStatus().name(), vacancy.getEndDate(),
                record.confirmedAt(), alreadyConfirmed);
    }

    /** A worked-out cancel or shorten. */
    private record Plan(CancellationAction action, LocalDate lastKeptDay, boolean todayKept,
                        CancellationQuoteRequest facts, CancellationQuote quote, String fingerprint) {
    }
}
