package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactService;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeSavedEvent;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeWithdrawnEvent;
import in.anytimework.atwbackend.payroll.changenotice.application.SettingImpactScope;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.engine.CancellationCompensation;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.SalaryMonth;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDaysMode;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingRepository;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingStatus;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.CancellationWindowsValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.MonthDaysValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.NumberValue;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Payroll Settings (plan §4.4, §10, §11): every key with its value now and its scheduled changes, one key's history,
 * the impact preview, scheduling a change from a future date, and cancelling a change still ahead.
 *
 * <p><b>Flow:</b> {@code AdminPayrollSettingController} → this service → {@link PayrollSettingRepository} →
 * PostgreSQL. {@link PayrollSettingValues} checks and converts the values; this class checks dates, reasons and the
 * rules that look at other rows.</p>
 *
 * <p><b>Transactions:</b> reads are read-only. Each write is one transaction that first takes the settings advisory
 * lock, so two Super Admins changing settings at once run one after the other and the cross-row checks (one live row
 * per date, the grace period's minimum ≤ default ≤ maximum on every date) stay correct. Rows are never edited.</p>
 *
 * <p><b>Impact and notices to companies</b> (payroll redesign step 2d): the preview also counts the running vacancies,
 * workers and companies the change reaches ({@link ChangeImpactService#settingPreview}, by the setting's
 * {@link SettingImpactScope}). Scheduling a change of a setting that reaches running vacancies publishes
 * {@link PayrollChangeSavedEvent}, and cancelling one {@link PayrollChangeWithdrawnEvent}, in the same transaction;
 * payroll's change notices email the companies after it commits. A setting of scope NONE (used only for new Pay
 * Structures, new vacancies or internal checks) publishes nothing.</p>
 */
@Service
@Transactional(readOnly = true)
public class PayrollSettingService {

    /** The one advisory-lock key every settings write takes: the ASCII bytes of "PAYSETNG". */
    static final long WRITE_LOCK_KEY = 0x5041595345544E47L;

    static final String REASON_REQUIRED = "Reason is required.";
    static final String PICK_A_FUTURE_DATE = "Pick a future date.";
    static final String FIRST_OF_MONTH = "This setting can change only from the 1st of a month.";
    static final String CANCELLED_MESSAGE = "Scheduled change cancelled.";
    /** Added to the Month days preview when the new value is Fixed (see {@link #fixedMonthDaysNote}). */
    static final String FIXED_MONTH_DAYS_NOTE = "Fixed adds a month-end adjustment line to each Salary worker's month."
            + " Until the CA confirms how statutory treats it, the line carries no PF, ESIC, Bonus or EL, so keep"
            + " Calendar in production.";

    private static final Set<PayrollSettingKey> GRACE = EnumSet.of(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES,
            PayrollSettingKey.GRACE_PERIOD_MIN_MINUTES, PayrollSettingKey.GRACE_PERIOD_MAX_MINUTES);

    private final PayrollSettingRepository settings;
    private final PayrollSettingValues values;
    private final PayrollSettingReader reader;
    private final AdminActorLookupService adminActorLookup;
    private final OvertimeReachWarnings overtimeReachWarnings;
    private final ChangeImpactService impacts;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public PayrollSettingService(PayrollSettingRepository settings, PayrollSettingValues values,
                                 PayrollSettingReader reader, AdminActorLookupService adminActorLookup,
                                 OvertimeReachWarnings overtimeReachWarnings, ChangeImpactService impacts,
                                 ApplicationEventPublisher events, Clock clock) {
        this.settings = settings;
        this.values = values;
        this.reader = reader;
        this.adminActorLookup = adminActorLookup;
        this.overtimeReachWarnings = overtimeReachWarnings;
        this.impacts = impacts;
        this.events = events;
        this.clock = clock;
    }

    // ================================================================================================== reads

    /** Every setting in screen order with the value in force on {@code asOf} (default today) and the later changes. */
    public List<PayrollSettingView> list(LocalDate asOf) {
        LocalDate date = asOf != null ? asOf : today();
        Map<PayrollSettingKey, List<PayrollSetting>> live = liveRowsByKey();
        Map<UUID, String> names = adminNames(live.values().stream().flatMap(List::stream).toList());
        List<PayrollSettingView> views = new ArrayList<>();
        for (PayrollSettingKey key : PayrollSettingKey.values()) {
            views.add(view(key, live.getOrDefault(key, List.of()), date, names));
        }
        return views;
    }

    /** One setting's whole history, newest date first, cancelled changes included. */
    public List<PayrollSettingRowView> history(PayrollSettingKey key) {
        List<PayrollSetting> rows = settings.findBySettingKeyOrderByEffectiveFromDescCreatedAtDesc(
                Objects.requireNonNull(key, "key"));
        Map<UUID, String> names = adminNames(rows);
        return rows.stream().map(row -> rowView(row, names)).toList();
    }

    /**
     * The impact preview: runs the same checks as {@link #schedule} except the reason (422 with the problems), then
     * says in plain words what changes, with a worked example where the mockup has one, lists the warnings
     * {@link #schedule} would give ({@link OvertimeReachWarnings}), and counts the running vacancies, workers and
     * companies the change reaches ({@link ChangeImpactService#settingPreview}, step 2d). Saves nothing.
     */
    public PayrollSettingPreviewView preview(ScheduleSettingChangeCommand command) {
        Evaluation evaluation = evaluate(command, false);
        PayrollSettingKey key = command.key();
        String before = PayrollSettingValues.display(key, evaluation.before());
        String after = PayrollSettingValues.display(key, evaluation.value());
        String text = "Impact preview (example): " + before + " → " + after + ". Applies from "
                + PayText.date(command.effectiveFrom()) + " for all companies (it follows the date): earlier dates "
                + "keep the old value, and closed months never change." + example(key, evaluation, command.effectiveFrom());
        return new PayrollSettingPreviewView(key, command.effectiveFrom(),
                evaluation.before() == null ? null : values.apiValue(evaluation.before()), before,
                values.apiValue(evaluation.value()), after, text,
                overtimeReachWarnings.warnings(key, evaluation.value(), evaluation.before(), command.effectiveFrom()),
                impacts.settingPreview(key, evaluation.before(), evaluation.value(), command.effectiveFrom()));
    }

    // ================================================================================================== writes

    /**
     * "Schedule a change": a new row for {@code key} from a future date, with a reason. Its warnings never block: a
     * lower forgotten check-out cut-off or a higher earliest check-in that leaves published vacancies with overtime that
     * can never be recorded is named ({@link OvertimeReachWarnings}, plan §18 AO-Q2's reverse case). When the setting
     * reaches running vacancies ({@link SettingImpactScope#notifiesCompanies()}), it publishes
     * {@link PayrollChangeSavedEvent} in this transaction, so their companies are emailed once it commits (step 2d).
     */
    @Transactional
    public PayrollSettingChangeResult schedule(ScheduleSettingChangeCommand command) {
        Objects.requireNonNull(command, "command");
        settings.acquireWriteLock(WRITE_LOCK_KEY);
        Evaluation evaluation = evaluate(command, true);
        List<String> warnings = overtimeReachWarnings.warnings(command.key(), evaluation.value(), evaluation.before(),
                command.effectiveFrom());
        PayrollSettingValues.Columns columns = values.encode(evaluation.value());
        PayrollSetting row = new PayrollSetting(command.key(), columns.number(), columns.text(), columns.json(),
                command.effectiveFrom(), PayText.cleanName(command.reason()));
        PayrollSetting saved = settings.save(row);
        if (SettingImpactScope.of(command.key()).notifiesCompanies()) {
            events.publishEvent(new PayrollChangeSavedEvent(ChangeSourceKind.PAYROLL_SETTING, saved.getId()));
        }
        String message = command.key().label() + " changes to " + PayrollSettingValues.display(command.key(),
                evaluation.value()) + " from " + PayText.date(command.effectiveFrom())
                + ". Until then the current value stays.";
        return new PayrollSettingChangeResult(viewNow(command.key()), message, warnings);
    }

    /**
     * Cancels a change whose date is still ahead (plan §11 Settings rule 3). Kept as CANCELLED for the history. When
     * the setting reaches running vacancies, it publishes {@link PayrollChangeWithdrawnEvent} in this transaction, so
     * the companies told about the change hear that it is withdrawn once the cancel commits (step 2d).
     */
    @Transactional
    public PayrollSettingChangeResult cancel(UUID id) {
        settings.acquireWriteLock(WRITE_LOCK_KEY);
        PayrollSetting row = settings.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payroll setting change not found"));
        if (!row.isLive()) {
            throw new BusinessRuleException("This change was already cancelled.");
        }
        if (!row.getEffectiveFrom().isAfter(today())) {
            throw new BusinessRuleException("This value is in force since " + PayText.date(row.getEffectiveFrom())
                    + ". A value in force can't be cancelled; schedule a new change instead.");
        }
        if (GRACE.contains(row.getSettingKey())) {
            throwIfProblems(graceProblems(liveRowsByKey(), null, row.getId(), row.getEffectiveFrom()));
        }
        List<String> warnings = settings.findBySettingKeyAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                        row.getSettingKey(), PayrollSettingStatus.ACTIVE, row.getEffectiveFrom()).stream()
                .map(later -> "The later change from " + PayText.date(later.getEffectiveFrom()) + " was scheduled "
                        + "while this one was, so check that it still makes sense.")
                .toList();
        row.cancel();
        settings.save(row);
        if (SettingImpactScope.of(row.getSettingKey()).notifiesCompanies()) {
            events.publishEvent(new PayrollChangeWithdrawnEvent(ChangeSourceKind.PAYROLL_SETTING, row.getId()));
        }
        return new PayrollSettingChangeResult(viewNow(row.getSettingKey()), CANCELLED_MESSAGE, warnings);
    }

    // ================================================================================================== checks

    /** The checked new value and the value it replaces on its date. */
    private record Evaluation(SettingValue value, SettingValue before) {
    }

    /** A proposed row for the grace check: {@code key} becomes {@code value} from {@code from}. */
    private record Proposal(PayrollSettingKey key, BigDecimal value, LocalDate from) {
    }

    /**
     * Plan §11 Settings rules 1, 2 and 4 with the mockup's texts ({@code msetsave}): reason (when saving), a future
     * date, the 1st of a month for Month days, the value's type and limits; then, once those pass, one live row per
     * date, "not the value already in force on that date", and the grace period's order. Every problem is collected.
     */
    private Evaluation evaluate(ScheduleSettingChangeCommand command, boolean saving) {
        Objects.requireNonNull(command.key(), "key");
        PayrollSettingKey key = command.key();
        LocalDate from = command.effectiveFrom();
        List<ApiError.FieldError> problems = new ArrayList<>();

        if (saving && PayText.cleanName(command.reason()).isEmpty()) {
            problems.add(new ApiError.FieldError("reason", REASON_REQUIRED));
        }
        if (from == null || !from.isAfter(today())) {
            problems.add(new ApiError.FieldError("effectiveFrom", PICK_A_FUTURE_DATE));
        } else if (key.firstOfMonthOnly() && from.getDayOfMonth() != 1) {
            problems.add(new ApiError.FieldError("effectiveFrom", FIRST_OF_MONTH));
        }
        PayrollSettingValues.Parsed parsed = values.parse(key, command.value());
        problems.addAll(parsed.problems());
        throwIfProblems(problems);

        Map<PayrollSettingKey, List<PayrollSetting>> live = liveRowsByKey();
        boolean taken = live.getOrDefault(key, List.of()).stream().anyMatch(r -> r.getEffectiveFrom().equals(from));
        if (taken) {
            problems.add(new ApiError.FieldError("effectiveFrom", "A change from " + PayText.date(from)
                    + " is already scheduled. Cancel it first."));
        }
        SettingValue before = reader.valueOn(key, from).orElse(null);
        if (!taken && PayrollSettingValues.same(before, parsed.value())) {
            problems.add(new ApiError.FieldError("value", "That is already the value on " + PayText.date(from) + "."));
        }
        if (problems.isEmpty() && GRACE.contains(key)) {
            BigDecimal number = ((NumberValue) parsed.value()).number();
            problems.addAll(graceProblems(live, new Proposal(key, number, from), null, from));
        }
        throwIfProblems(problems);
        return new Evaluation(parsed.value(), before);
    }

    /**
     * The grace period's minimum ≤ default ≤ maximum must hold on {@code from} and on every later date one of the
     * three changes, with {@code proposal} added and the row {@code removedId} taken away. Dates where one of the
     * three has no value are skipped. Reports the first date that breaks it.
     */
    private static List<ApiError.FieldError> graceProblems(Map<PayrollSettingKey, List<PayrollSetting>> live,
                                                           Proposal proposal, UUID removedId, LocalDate from) {
        Map<PayrollSettingKey, List<Proposal>> timeline = new EnumMap<>(PayrollSettingKey.class);
        TreeSet<LocalDate> dates = new TreeSet<>();
        dates.add(from);
        for (PayrollSettingKey key : GRACE) {
            List<Proposal> entries = new ArrayList<>();
            for (PayrollSetting row : live.getOrDefault(key, List.of())) {
                if (!row.getId().equals(removedId) && row.getValueNumber() != null) {
                    entries.add(new Proposal(key, row.getValueNumber(), row.getEffectiveFrom()));
                }
            }
            if (proposal != null && proposal.key() == key) {
                entries.add(proposal);
            }
            entries.forEach(e -> {
                if (e.from().isAfter(from)) {
                    dates.add(e.from());
                }
            });
            timeline.put(key, entries);
        }
        for (LocalDate date : dates) {
            BigDecimal min = valueOn(timeline.get(PayrollSettingKey.GRACE_PERIOD_MIN_MINUTES), date);
            BigDecimal def = valueOn(timeline.get(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES), date);
            BigDecimal max = valueOn(timeline.get(PayrollSettingKey.GRACE_PERIOD_MAX_MINUTES), date);
            if (min == null || def == null || max == null) {
                continue;
            }
            if (min.compareTo(def) > 0 || def.compareTo(max) > 0) {
                return List.of(new ApiError.FieldError("value", "On " + PayText.date(date) + " the grace period "
                        + "would be minimum " + PayText.fmtv(min) + ", default " + PayText.fmtv(def) + " and maximum "
                        + PayText.fmtv(max) + " minutes: the default must be between the minimum and the maximum."));
            }
        }
        return List.of();
    }

    private static BigDecimal valueOn(List<Proposal> entries, LocalDate date) {
        return entries.stream().filter(e -> !e.from().isAfter(date))
                .max((a, b) -> a.from().compareTo(b.from()))
                .map(Proposal::value).orElse(null);
    }

    private static void throwIfProblems(List<ApiError.FieldError> problems) {
        if (problems.isEmpty()) {
            return;
        }
        String message = problems.size() == 1 ? problems.get(0).message()
                : "The change has " + problems.size() + " problems. Fix them and try again.";
        throw new BusinessRuleException(message, problems);
    }

    // ================================================================================================== preview

    /** The mockup's worked examples ({@code msetpreview}); empty for every other key. */
    private String example(PayrollSettingKey key, Evaluation evaluation, LocalDate from) {
        return switch (key) {
            case MONTH_DAYS -> " Example (salary ₹20,000, 31-day month, 2 unpaid absences): "
                    + PayText.inr(monthExample(evaluation.before())) + " now → "
                    + PayText.inr(monthExample(evaluation.value())) + "." + fixedMonthDaysNote(evaluation.value());
            case CANCELLATION_WINDOWS -> " Example (Daily ₹1,000, 5 booked workers, cancelled 10 h before the shift): "
                    + PayText.inr(cancelExample(evaluation.before(), new BigDecimal("1000"), 5, BigDecimal.TEN)) + " now → "
                    + PayText.inr(cancelExample(evaluation.value(), new BigDecimal("1000"), 5, BigDecimal.TEN))
                    + ". Cancels confirmed before the date keep the old windows.";
            case CANCELLATION_PIECE_RATE_DAY_WAGE -> {
                SettingValue windows = reader.valueOn(PayrollSettingKey.CANCELLATION_WINDOWS, from).orElse(null);
                if (windows == null) {
                    yield "";
                }
                BigDecimal three = new BigDecimal("3");
                yield " Example (Piece Rate, 4 booked workers, cancelled within 3 h): "
                        + PayText.inr(cancelExample(windows, number(evaluation.before()), 4, three)) + " now → "
                        + PayText.inr(cancelExample(windows, number(evaluation.value()), 4, three)) + ".";
            }
            default -> "";
        };
    }

    /**
     * Mockup {@code monthCalc} for a full 31-day month with 2 unpaid absences, through the engine's Salary month formula
     * (plan Example 4): salary − absences × salary ÷ M, never below 0, where M is 31 (Calendar) or N (Fixed).
     * {@code null} (no value) prints as —.
     */
    private static BigDecimal monthExample(SettingValue value) {
        if (!(value instanceof MonthDaysValue(MonthDays monthDays))) {
            return null;
        }
        int days = 31;
        int m = monthDays.mode() == MonthDaysMode.FIXED ? monthDays.days() : days;
        return SalaryMonth.calculate(new BigDecimal("20000"), days, days, 2, m).monthTotal();
    }

    /**
     * The Salary day credits always use the calendar days (plan §18 AI-8); Fixed Month days is applied by a month-end
     * adjustment line added to each Salary worker's month (payroll redesign step 2b). For now that line carries no
     * statutory, Bonus or EL (interim, until the CA confirms how statutory treats it), so when the new value is Fixed
     * the preview says so, and advises keeping Calendar in production, instead of refusing it. Empty for Calendar.
     */
    private static String fixedMonthDaysNote(SettingValue value) {
        boolean fixed = value instanceof MonthDaysValue(MonthDays monthDays) && monthDays.mode() == MonthDaysMode.FIXED;
        return fixed ? " " + FIXED_MONTH_DAYS_NOTE : "";
    }

    /**
     * Mockup {@code cancelComp}, through the engine's Cancellation Compensation arithmetic (plan Example 14): one-day
     * wage × the window's % for {@code hoursLeft} × booked workers.
     */
    private static BigDecimal cancelExample(SettingValue windowsValue, BigDecimal oneDayWage, int workers,
                                            BigDecimal hoursLeft) {
        if (!(windowsValue instanceof CancellationWindowsValue(List<CancellationWindow> windows)) || oneDayWage == null) {
            return null;
        }
        BigDecimal percent = CancellationCompensation.windowPercent(windows, hoursLeft);
        return CancellationCompensation.share(oneDayWage, percent).multiply(BigDecimal.valueOf(workers));
    }

    private static BigDecimal number(SettingValue value) {
        return value instanceof NumberValue(BigDecimal number) ? number : null;
    }

    // ================================================================================================== helpers

    /** The live rows by key, of the keys this version knows only (rows of a key added later are never loaded). */
    private Map<PayrollSettingKey, List<PayrollSetting>> liveRowsByKey() {
        Map<PayrollSettingKey, List<PayrollSetting>> byKey = new EnumMap<>(PayrollSettingKey.class);
        for (PayrollSetting row : settings.findByStatusAndSettingKeyInOrderByEffectiveFromAsc(PayrollSettingStatus.ACTIVE,
                EnumSet.allOf(PayrollSettingKey.class))) {
            byKey.computeIfAbsent(row.getSettingKey(), k -> new ArrayList<>()).add(row);
        }
        return byKey;
    }

    private PayrollSettingView viewNow(PayrollSettingKey key) {
        List<PayrollSetting> live = liveRowsByKey().getOrDefault(key, List.of());
        return view(key, live, today(), adminNames(live));
    }

    /** {@code live} is the key's live rows in date order. */
    private PayrollSettingView view(PayrollSettingKey key, List<PayrollSetting> live, LocalDate date,
                                    Map<UUID, String> names) {
        PayrollSetting current = null;
        List<PayrollSettingRowView> upcoming = new ArrayList<>();
        for (PayrollSetting row : live) {
            if (row.getEffectiveFrom().isAfter(date)) {
                upcoming.add(rowView(row, names));
            } else {
                current = row;
            }
        }
        return new PayrollSettingView(key, key.choices(), key.numberRule(),
                current == null ? null : rowView(current, names), upcoming);
    }

    private PayrollSettingRowView rowView(PayrollSetting row, Map<UUID, String> names) {
        Optional<SettingValue> value = values.decode(row);
        return new PayrollSettingRowView(row.getId(), row.getSettingKey(), value.map(values::apiValue).orElse(null),
                PayrollSettingValues.display(row.getSettingKey(), value.orElse(null)), row.getEffectiveFrom(),
                row.getReason(), row.getStatus(), ActorRefs.fromAuditString(row.getCreatedBy(), names),
                row.getCreatedAt());
    }

    private Map<UUID, String> adminNames(Collection<PayrollSetting> rows) {
        Set<UUID> ids = ActorRefs.parseableAdminIds(rows.stream().map(PayrollSetting::getCreatedBy).toList());
        return ids.isEmpty() ? Map.of() : adminActorLookup.findNames(ids);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
