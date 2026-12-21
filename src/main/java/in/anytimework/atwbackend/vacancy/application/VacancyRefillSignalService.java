package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyRefillSignal;
import in.anytimework.atwbackend.vacancy.domain.VacancyRefillSignalRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyRefillSignalStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Detects "this vacancy's slot needs a replacement worker" and raises/closes a queryable
 * {@link VacancyRefillSignal} row - deliberately NOT a candidate-outreach/matching/notification engine
 * (building worker-discovery and push-notification delivery is explicitly out of scope this round - see
 * the governing spec's own Sec 6.5 and this phase's task brief: "the outreach queue runs" needs a
 * worker-portal/matching system that does not exist in this codebase at all yet). This class only ever
 * detects the condition and exposes it as data for a later phase (or, today, an admin reading the GET
 * endpoint below) to act on - the exact same "detect, expose as data, defer the actual downstream action"
 * pattern {@code VacancyApplicationService}'s own class Javadoc already establishes for auto-refill in
 * general, and {@code attendance.application.ManualAttendanceService}'s forgotten-checkout scheduled-sweep
 * deferral establishes for a different, equally out-of-scope downstream action.
 *
 * <p><strong>{@link #triggerIfEligible} - called from every assignment-ending path in this module</strong>
 * ({@code VacancyApplicationService.removeWorker}, {@code VacancyAssignmentLookupServiceImpl.endAssignment} -
 * itself the single entry point both the attendance module's system-driven endings AND
 * {@code VacancyService.update}'s end-date-extension overlap check call through), always AFTER
 * {@code vacancy.headcountFilled} has already been decremented and the owning vacancy row's pessimistic
 * lock is already held for the rest of that same transaction - this method itself takes no lock of its
 * own, it relies entirely on its caller already holding one. Fires an {@code OPEN} signal only when ALL
 * of: {@code autoRefillEnabled} is true, {@code headcountFilled < headcountRequired} (a genuine open slot,
 * not just "a worker left but the vacancy was already overfilled" - cannot happen today but is correct
 * defense-in-depth), and at least {@code AUTO_REFILL_MIN_DAYS_REMAINING} days remain between today and
 * {@code vacancy.endDate} (not worth chasing a replacement for a vacancy about to end anyway). Never
 * raises a second {@code OPEN} signal while one already exists for this vacancy (checked-before-insert,
 * backed by a partial unique index as a structural guarantee - see {@link VacancyRefillSignal}'s own
 * class Javadoc).</p>
 *
 * <p><strong>{@link #closeOpenSignal} - called from {@code VacancyApplicationService.directAssign}</strong>
 * on every successful direct assignment (a no-op if no signal is currently {@code OPEN} for this vacancy):
 * a replacement worker having just been placed into this vacancy is exactly "the slot was refilled" per
 * the governing spec's own wording, regardless of whether this particular assignment was the one that
 * happened to fill the LAST open slot - closing eagerly on every successful assign is simpler and
 * harmless (an {@code OPEN} signal for a vacancy that still has further open slots after this assign would
 * simply be re-raised the next time a worker on it leaves, by the next {@link #triggerIfEligible} call).</p>
 *
 * <p><strong>Deliberately NOT built this round</strong> (flagged explicitly, not a silent gap): a scheduled
 * sweep that closes a stale {@code OPEN} signal once a vacancy's {@code endDate} later drifts to within
 * {@code AUTO_REFILL_MIN_DAYS_REMAINING} days without ever being refilled. {@code status = 'CLOSED'}
 * already names this as a real, intended closing path (see the migration's own column comment) - building
 * the sweep itself is a separate, small piece of future work, out of this round's scope per the same
 * "detect/expose, defer the downstream action" boundary this whole class observes.</p>
 */
@Service
public class VacancyRefillSignalService {

    private final VacancyRefillSignalRepository signals;
    private final VacancyRepository vacancies;
    private final PayrollSettingLookup payrollSettingLookup;
    private final Clock clock;

    public VacancyRefillSignalService(VacancyRefillSignalRepository signals, VacancyRepository vacancies,
                                      PayrollSettingLookup payrollSettingLookup, Clock clock) {
        this.signals = signals;
        this.vacancies = vacancies;
        this.payrollSettingLookup = payrollSettingLookup;
        this.clock = clock;
    }

    @Transactional
    public void triggerIfEligible(Vacancy vacancy, AssignmentEndedReason reason) {
        if (!vacancy.isAutoRefillEnabled()) {
            return;
        }
        if (vacancy.getHeadcountFilled() >= vacancy.getHeadcountRequired()) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        long daysRemaining = ChronoUnit.DAYS.between(today, vacancy.getEndDate());
        BigDecimal minDaysRemaining = payrollSettingLookup.getNumber(PayrollSettingKey.AUTO_REFILL_MIN_DAYS_REMAINING, today);
        if (BigDecimal.valueOf(daysRemaining).compareTo(minDaysRemaining) < 0) {
            return;
        }
        if (signals.existsByVacancyIdAndStatus(vacancy.getId(), VacancyRefillSignalStatus.OPEN)) {
            return;
        }
        signals.save(new VacancyRefillSignal(vacancy.getId(), clock.instant(), reason));
    }

    @Transactional
    public void closeOpenSignal(UUID vacancyId) {
        signals.findByVacancyIdAndStatus(vacancyId, VacancyRefillSignalStatus.OPEN).ifPresent(signal -> {
            signal.close(clock.instant());
            signals.save(signal);
        });
    }

    /** Admin GET - every currently {@code OPEN} signal, optionally filtered to one company's own vacancies. */
    @Transactional(readOnly = true)
    public PageResponse<VacancyRefillSignalView> listOpen(UUID companyId, Pageable pageable) {
        Page<VacancyRefillSignal> page = companyId != null
                ? signals.findByStatusAndVacancyCompanyId(VacancyRefillSignalStatus.OPEN, companyId, pageable)
                : signals.findByStatus(VacancyRefillSignalStatus.OPEN, pageable);
        Map<UUID, Vacancy> vacanciesById = new HashMap<>();
        for (Vacancy v : vacancies.findAllById(page.getContent().stream().map(VacancyRefillSignal::getVacancyId).distinct().toList())) {
            vacanciesById.put(v.getId(), v);
        }
        return PageResponse.from(page.map(s -> toView(s, vacanciesById.get(s.getVacancyId()))));
    }

    private static VacancyRefillSignalView toView(VacancyRefillSignal signal, Vacancy vacancy) {
        return new VacancyRefillSignalView(signal.getId(), signal.getVacancyId(),
                vacancy != null ? vacancy.getVacancyCode() : "Unknown vacancy",
                vacancy != null ? vacancy.getCompanyId() : null, signal.getTriggeredAt(), signal.getTriggeredReason(),
                signal.getStatus(), signal.getClosedAt(), signal.getCreatedAt());
    }
}
