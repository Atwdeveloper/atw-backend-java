package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeSavedEvent;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeWithdrawnEvent;
import in.anytimework.atwbackend.payroll.changenotice.application.SettingImpactScope;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.settings.domain.NumberRule;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingRepository;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingStatus;
import in.anytimework.atwbackend.payroll.settings.domain.SettingGroup;
import in.anytimework.atwbackend.payroll.settings.domain.SettingType;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Payroll Settings against the real {@code atw_test} database after V70, V74 and V78: the migrated and seeded values,
 * scheduling and cancelling with every rule and text, the preview's worked examples, and the lookups other modules
 * read. (The old-engine statutory adapter and its two settings were deleted in step 1f; V78 added the earliest
 * check-in and the forgotten check-out cut-off in step 1h-2.) {@code @Transactional}: every test rolls back, so the
 * migrated rows are all each test sees. That also holds for the change-notice events of step 2d: they are recorded
 * here ({@code @RecordApplicationEvents}), but no save commits, so no company is ever emailed.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RecordApplicationEvents
class PayrollSettingServiceIntegrationTest {

    private static final String REASON = "Integration test";

    @Autowired
    private PayrollSettingService service;
    @Autowired
    private PayrollSettingRepository rows;
    @Autowired
    private PayrollSettingLookup lookup;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private Clock clock;
    @Autowired
    private ApplicationEvents events;

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private LocalDate firstOfNextMonth() {
        return today().withDayOfMonth(1).plusMonths(1);
    }

    private ScheduleSettingChangeCommand change(PayrollSettingKey key, String value, LocalDate from, String reason) {
        return new ScheduleSettingChangeCommand(key, value == null ? null : json.readTree(value), from, reason);
    }

    private PayrollSettingChangeResult schedule(PayrollSettingKey key, String value, LocalDate from) {
        return service.schedule(change(key, value, from, REASON));
    }

    private BusinessRuleException refused(ScheduleSettingChangeCommand command) {
        Throwable thrown = catchThrowable(() -> service.schedule(command));
        assertThat(thrown).isInstanceOf(BusinessRuleException.class);
        return (BusinessRuleException) thrown;
    }

    /** Schedules {@code value} from a future date with a reason, so the value is the one problem; returns its text. */
    private String refusedValue(PayrollSettingKey key, String value) {
        BusinessRuleException ex = refused(change(key, value, today().plusDays(3), REASON));
        assertThat(ex.getFieldErrors()).singleElement().satisfies(problem -> {
            assertThat(problem.field()).isEqualTo("value");
            assertThat(problem.message()).isEqualTo(ex.getMessage());
        });
        return ex.getMessage();
    }

    private Map<PayrollSettingKey, PayrollSettingView> byKey(List<PayrollSettingView> views) {
        return views.stream().collect(Collectors.toMap(PayrollSettingView::key, Function.identity()));
    }

    // ============================================================================================== V70

    @Test
    void list_hasEveryKeyInScreenOrder_withTheMigratedAndSeededValues() {
        List<PayrollSettingView> list = service.list(null);

        assertThat(list).extracting(PayrollSettingView::key).containsExactly(PayrollSettingKey.values());
        assertThat(list).hasSize(28).allSatisfy(v -> {
            assertThat(v.current()).as(v.key() + " has a value today").isNotNull();
            assertThat(v.current().effectiveFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
            assertThat(v.upcoming()).isEmpty();
        });
        Map<PayrollSettingKey, PayrollSettingView> views = byKey(list);
        assertThat(views.get(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS).current().displayValue()).isEqualTo("8 hours");
        assertThat(views.get(PayrollSettingKey.BILLING_DAY).current()) // V81, step 1h-4
                .extracting(PayrollSettingRowView::displayValue, PayrollSettingRowView::reason)
                .containsExactly("5 of the month", "Starting value (plan §18 AJ-20)");
        assertThat(views.get(PayrollSettingKey.SALARY_MIN_WAGE_CHECK_DAYS).current())
                .extracting(PayrollSettingRowView::displayValue, PayrollSettingRowView::reason)
                .containsExactly("26 days", "Copied from the old payroll rates (V70)");
        assertThat(views.get(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT).current())
                .extracting(PayrollSettingRowView::value, PayrollSettingRowView::reason)
                .containsExactly("WARN", "Copied from the old payroll settings (V70)");
        assertThat(views.get(PayrollSettingKey.MONTH_DAYS).current())
                .extracting(PayrollSettingRowView::displayValue, PayrollSettingRowView::reason)
                .containsExactly("Calendar (28–31)", "Starting value (plan §4.4)");
        assertThat(views.get(PayrollSettingKey.NIGHT_SHIFT_WINDOW).current().displayValue()).isEqualTo("22:00–06:00");
        assertThat(views.get(PayrollSettingKey.MONTH_END_NET_ROUNDING).current()) // V98, step 2c
                .extracting(PayrollSettingRowView::value, PayrollSettingRowView::displayValue,
                        PayrollSettingRowView::reason)
                .containsExactly("UP_TO_RUPEE", "Up to the rupee", "Starting value (plan §18 AZ-4)");
        assertThat(views.get(PayrollSettingKey.MONTH_END_NET_ROUNDING).choices()).hasSize(2);
        assertThat(views.get(PayrollSettingKey.MONTH_END_NET_ROUNDING).key().firstOfMonthOnly()).isTrue();
        assertThat(views.get(PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT).current().displayValue()).isEqualTo("50% of gross");
        assertThat(views.get(PayrollSettingKey.CANCELLATION_WINDOWS).current().displayValue())
                .isEqualTo("No applicant or more than 24 h: 0% · within 24 h: 25% · within 12 h: 50% · within 3 h: 100%");
        assertThat(views.get(PayrollSettingKey.BONUS_EL_PAYOUT_SALARY).current().displayValue()).isEqualTo("Into the fund");
        assertThat(views.get(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT).choices()).hasSize(2);
        assertThat(views.get(PayrollSettingKey.GST_PERCENT).numberRule().max()).isEqualByComparingTo("100");

        // V78's two attendance settings (step 1h-2), in the Attendance & vacancy group right after the grace period.
        assertThat(list).extracting(PayrollSettingView::key).containsSequence(
                PayrollSettingKey.GRACE_PERIOD_MAX_MINUTES, PayrollSettingKey.EARLIEST_CHECK_IN_HOURS,
                PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS);
        assertThat(List.of(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS,
                PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS))
                .extracting(PayrollSettingKey::group, PayrollSettingKey::type, PayrollSettingKey::unit)
                .containsOnly(tuple(SettingGroup.ATTENDANCE_AND_VACANCY, SettingType.NUMBER, "hours"));
        assertThat(views.get(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS).current())
                .extracting(PayrollSettingRowView::displayValue, PayrollSettingRowView::reason)
                .containsExactly("2 hours", "Starting value (plan §18 AM-12)");
        assertThat(views.get(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS).current())
                .extracting(PayrollSettingRowView::displayValue, PayrollSettingRowView::reason)
                .containsExactly("4 hours", "Starting value (plan §18 AL-10)");
    }

    @Test
    void v70_droppedTheOldRateTable_andItsSixPermissionCodes_withoutRemappingThem() {
        assertThat(jdbc.queryForObject("SELECT to_regclass('payroll_rate') IS NULL", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_permission WHERE code LIKE 'payroll\\_rate.%' "
                + "OR code LIKE 'payroll\\_setting.%'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_setting WHERE reason IS NULL OR btrim(reason) = ''",
                Integer.class)).isZero();
    }

    /** A stored row whose key the enum no longer has would make every settings read fail, so V74 deleted them. */
    @Test
    void v74_deletedTheTwoOldEngineSettings_soEveryStoredKeyIsKnown() {
        List<String> stored = jdbc.queryForList("SELECT DISTINCT setting_key FROM payroll_setting", String.class);
        List<String> known = Arrays.stream(PayrollSettingKey.values()).map(Enum::name).toList();

        assertThat(stored).doesNotContain("DEFAULT_BONUS_PERCENT", "DEFAULT_EL_PERCENT").isSubsetOf(known);
    }

    /**
     * The limits the screen gets for V78's two attendance settings (step 1h-2): whole hours, 0 to 12 for the earliest
     * check-in (0 = from the shift start) and 1 to 12 for the forgotten check-out cut-off, both ends allowed.
     */
    @Test
    void v78_theEarliestCheckInAndTheCutOff_takeWholeHours_0To12And1To12() {
        Map<PayrollSettingKey, PayrollSettingView> views = byKey(service.list(null));

        NumberRule earliest = views.get(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS).numberRule();
        assertThat(earliest.min()).isEqualByComparingTo("0");
        assertThat(earliest.max()).isEqualByComparingTo("12");
        assertThat(earliest.minExclusive()).isFalse();
        assertThat(earliest.wholeNumber()).isTrue();
        NumberRule cutOff = views.get(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS).numberRule();
        assertThat(cutOff.min()).isEqualByComparingTo("1");
        assertThat(cutOff.max()).isEqualByComparingTo("12");
        assertThat(cutOff.minExclusive()).isFalse();
        assertThat(cutOff.wholeNumber()).isTrue();
    }

    // ============================================================================================== schedule

    @Test
    void schedule_addsAFutureValue_theCurrentOneStays_andTheLookupFollowsTheDate() {
        LocalDate from = today().plusDays(3);

        PayrollSettingChangeResult result = schedule(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, "9", from);

        assertThat(result.message()).isEqualTo("Normal working-day hours changes to 9 hours from " + PayText.date(from)
                + ". Until then the current value stays.");
        assertThat(result.warnings()).isEmpty();
        assertThat((BigDecimal) result.setting().current().value()).isEqualByComparingTo("8");
        assertThat(result.setting().upcoming()).singleElement().satisfies(row -> {
            assertThat((BigDecimal) row.value()).isEqualByComparingTo("9");
            assertThat(row.effectiveFrom()).isEqualTo(from);
            assertThat(row.reason()).isEqualTo(REASON);
            assertThat(row.status()).isEqualTo(PayrollSettingStatus.ACTIVE);
            assertThat(row.createdBy()).isNotNull();
        });
        assertThat(lookup.getNumber(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, from.minusDays(1))).isEqualByComparingTo("8");
        assertThat(lookup.getNumber(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, from)).isEqualByComparingTo("9");
        assertThat(service.history(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS)).extracting(PayrollSettingRowView::effectiveFrom)
                .containsExactly(from, LocalDate.of(2026, 1, 1));
        assertThat(byKey(service.list(from)).get(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS).current().displayValue())
                .as("asOf shows the value in force on that date").isEqualTo("9 hours");
    }

    @Test
    void schedule_storesEveryTypeAndReadsItBack() {
        LocalDate first = firstOfNextMonth();
        schedule(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\",\"days\":26}", first);
        schedule(PayrollSettingKey.NIGHT_SHIFT_WINDOW, "{\"start\":\"21:00\",\"end\":\"05:30\"}", first);
        schedule(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "\"BLOCK\"", first);
        schedule(PayrollSettingKey.CANCELLATION_WINDOWS,
                "[{\"percent\":0},{\"withinHours\":48,\"percent\":10},{\"withinHours\":6,\"percent\":100}]", first);

        Map<PayrollSettingKey, PayrollSettingView> views = byKey(service.list(first));
        assertThat(views.get(PayrollSettingKey.MONTH_DAYS).current().displayValue()).isEqualTo("Fixed: 26 days");
        assertThat(views.get(PayrollSettingKey.MONTH_DAYS).current().value())
                .isEqualTo(new PayrollSettingValues.MonthDaysJson("FIXED", 26));
        assertThat(lookup.getNightShiftWindow(first)).isEqualTo(new NightShiftWindow(LocalTime.of(21, 0), LocalTime.of(5, 30)));
        assertThat(lookup.getNightShiftWindow(first.minusDays(1)).text()).isEqualTo("22:00-06:00");
        assertThat(lookup.getChoice(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, first)).isEqualTo("BLOCK");
        assertThat(views.get(PayrollSettingKey.CANCELLATION_WINDOWS).current().displayValue())
                .isEqualTo("No applicant or more than 48 h: 0% · within 48 h: 10% · within 6 h: 100%");
    }

    @Test
    void schedule_refusesWithTheScreensTexts_oneProblemAtATime() {
        LocalDate first = firstOfNextMonth();

        assertThat(refused(change(PayrollSettingKey.GST_PERCENT, "20", first, "   ")).getFieldErrors())
                .extracting(ApiError.FieldError::field, ApiError.FieldError::message)
                .containsExactly(tuple("reason", "Reason is required."));
        assertThat(refused(change(PayrollSettingKey.GST_PERCENT, "20", today(), REASON))).hasMessage("Pick a future date.");
        assertThat(refused(change(PayrollSettingKey.GST_PERCENT, "20", null, REASON))).hasMessage("Pick a future date.");
        assertThat(refused(change(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\",\"days\":26}", first.plusDays(14),
                REASON))).hasMessage("This setting can change only from the 1st of a month.");
        assertThat(refused(change(PayrollSettingKey.GST_PERCENT, "18.00", first, REASON)))
                .hasMessage("That is already the value on " + PayText.date(first) + ".");
        assertThat(refused(change(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\",\"days\":35}", first, REASON)))
                .hasMessage("N must be between 20 and 31.");
    }

    @Test
    void schedule_collectsEveryProblem_underTheSummaryHeadline() {
        BusinessRuleException ex = refused(change(PayrollSettingKey.GST_PERCENT, "101", today().minusDays(1), null));

        assertThat(ex).hasMessage("The change has 3 problems. Fix them and try again.");
        assertThat(ex.getFieldErrors()).extracting(ApiError.FieldError::field)
                .containsExactly("reason", "effectiveFrom", "value");
        assertThat(ex.getStatus().value()).isEqualTo(422);
    }

    /**
     * V78's earliest check-in refuses more than 12 hours or a fraction, with the screen's texts, and saves nothing. No
     * accepted value is scheduled for either attendance setting here: the V78 range test covers what is allowed.
     */
    @Test
    void schedule_refusesAnEarliestCheckInAbove12OrNotWhole_andSavesNothing() {
        long before = rows.count();

        assertThat(refusedValue(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, "13"))
                .isEqualTo("Earliest check-in must be between 0 and 12 hours.");
        assertThat(refusedValue(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, "1.5"))
                .isEqualTo("Earliest check-in must be a whole number.");
        assertThat(rows.count()).isEqualTo(before);
    }

    /** V78's forgotten check-out cut-off refuses less than 1 hour, more than 12 or a fraction, and saves nothing. */
    @Test
    void schedule_refusesAForgottenCheckoutCutOffBelow1Above12OrNotWhole_andSavesNothing() {
        long before = rows.count();

        assertThat(refusedValue(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, "0"))
                .isEqualTo("Forgotten check-out cut-off must be between 1 and 12 hours.");
        assertThat(refusedValue(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, "13"))
                .isEqualTo("Forgotten check-out cut-off must be between 1 and 12 hours.");
        assertThat(refusedValue(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, "2.5"))
                .isEqualTo("Forgotten check-out cut-off must be a whole number.");
        assertThat(rows.count()).isEqualTo(before);
    }

    @Test
    void schedule_allowsOneLiveChangePerDate() {
        LocalDate from = today().plusDays(5);
        schedule(PayrollSettingKey.GST_PERCENT, "20", from);

        assertThat(refused(change(PayrollSettingKey.GST_PERCENT, "21", from, REASON)))
                .hasMessage("A change from " + PayText.date(from) + " is already scheduled. Cancel it first.");
    }

    @Test
    void theGracePeriod_staysMinimumDefaultMaximum_onEveryDate() {
        LocalDate d1 = today().plusDays(3);
        LocalDate d2 = today().plusDays(10);

        // today: minimum 0, default 30, maximum 60
        assertThat(refused(change(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES, "61", d1, REASON)))
                .hasMessage("On " + PayText.date(d1) + " the grace period would be minimum 0, default 61 and maximum 60 "
                        + "minutes: the default must be between the minimum and the maximum.");

        // a lower maximum from d2 makes a default that fits on d1 break on d2
        schedule(PayrollSettingKey.GRACE_PERIOD_MAX_MINUTES, "40", d2);
        assertThat(refused(change(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES, "50", d1, REASON)).getMessage())
                .startsWith("On " + PayText.date(d2) + " the grace period would be minimum 0, default 50 and maximum 40");
        schedule(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES, "35", d1);
    }

    @Test
    void cancel_reChecksTheGracePeriod_withoutTheCancelledRow() {
        LocalDate d1 = today().plusDays(3);
        LocalDate d2 = today().plusDays(10);
        UUID maxRaise = schedule(PayrollSettingKey.GRACE_PERIOD_MAX_MINUTES, "90", d1).setting().upcoming().get(0).id();
        schedule(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES, "80", d2);

        assertThatThrownBy(() -> service.cancel(maxRaise)).isInstanceOf(BusinessRuleException.class)
                .hasMessageStartingWith("On " + PayText.date(d2) + " the grace period would be minimum 0, default 80 "
                        + "and maximum 60");
    }

    // ============================================================================================== cancel

    @Test
    void cancel_aFutureChange_keepsItAsCancelled_freesTheDate_andWarnsAboutLaterOnes() {
        LocalDate d1 = today().plusDays(3);
        LocalDate d2 = today().plusDays(9);
        UUID first = schedule(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, "4", d1).setting().upcoming().get(0).id();
        schedule(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, "5", d2);

        PayrollSettingChangeResult result = service.cancel(first);

        assertThat(result.message()).isEqualTo("Scheduled change cancelled.");
        assertThat(result.warnings()).singleElement().asString().contains(PayText.date(d2));
        assertThat(result.setting().upcoming()).extracting(PayrollSettingRowView::effectiveFrom).containsExactly(d2);
        assertThat(service.history(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS))
                .extracting(PayrollSettingRowView::effectiveFrom, PayrollSettingRowView::status)
                .containsExactly(tuple(d2, PayrollSettingStatus.ACTIVE), tuple(d1, PayrollSettingStatus.CANCELLED),
                        tuple(LocalDate.of(2026, 1, 1), PayrollSettingStatus.ACTIVE));
        assertThat(lookup.getNumber(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, d1)).isEqualByComparingTo("3");
        schedule(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, "6", d1);

        assertThatThrownBy(() -> service.cancel(first)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("This change was already cancelled.");
    }

    @Test
    void cancel_refusesAValueInForce_andAnUnknownId() {
        UUID inForce = byKey(service.list(null)).get(PayrollSettingKey.GST_PERCENT).current().id();

        assertThatThrownBy(() -> service.cancel(inForce)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("This value is in force since 01-Jan-2026. A value in force can't be cancelled; schedule "
                        + "a new change instead.");
        assertThatThrownBy(() -> service.cancel(UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Payroll setting change not found");
    }

    // ============================================================================================== preview

    @Test
    void preview_givesTheMockupsWorkedExamples_andSavesNothing() {
        LocalDate first = firstOfNextMonth();
        long before = rows.count();

        PayrollSettingPreviewView month = service.preview(
                change(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\",\"days\":26}", first, null));
        PayrollSettingPreviewView windows = service.preview(change(PayrollSettingKey.CANCELLATION_WINDOWS,
                "[{\"percent\":0},{\"withinHours\":24,\"percent\":25},{\"withinHours\":12,\"percent\":60},"
                        + "{\"withinHours\":3,\"percent\":100}]", first, null));
        PayrollSettingPreviewView piece = service.preview(
                change(PayrollSettingKey.CANCELLATION_PIECE_RATE_DAY_WAGE, "350", first, null));

        assertThat(month.displayBefore()).isEqualTo("Calendar (28–31)");
        assertThat(month.displayAfter()).isEqualTo("Fixed: 26 days");
        assertThat(month.text()).startsWith("Impact preview (example): Calendar (28–31) → Fixed: 26 days. Applies from "
                + PayText.date(first) + " for all companies").contains("₹18,709.68 now → ₹18,461.54")
                .endsWith("₹18,461.54. " + PayrollSettingService.FIXED_MONTH_DAYS_NOTE);
        assertThat(windows.text()).contains("₹2,500.00 now → ₹3,000.00");
        assertThat(piece.text()).contains("₹1,200.00 now → ₹1,400.00");
        assertThat(rows.count()).isEqualTo(before);
    }

    @Test
    void preview_ofMonthDaysBackToCalendar_hasNoFixedNote() {
        LocalDate first = firstOfNextMonth();
        schedule(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\",\"days\":26}", first);

        PayrollSettingPreviewView month = service.preview(
                change(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"CALENDAR\"}", first.plusMonths(1), null));

        assertThat(month.text()).contains("Fixed: 26 days → Calendar (28–31)").contains("₹18,461.54 now → ₹18,709.68")
                .doesNotContain(PayrollSettingService.FIXED_MONTH_DAYS_NOTE).doesNotContain("month-end adjustment");
    }

    @Test
    void preview_runsTheSameChecks_exceptTheReason() {
        assertThatThrownBy(() -> service.preview(change(PayrollSettingKey.GST_PERCENT, "18", today(), null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage("Pick a future date.");
        assertThat(service.preview(change(PayrollSettingKey.GST_PERCENT, "20", today().plusDays(1), null)).text())
                .startsWith("Impact preview (example): 18% → 20%.");
    }

    /**
     * The preview also says which running vacancies the change reaches and whether their companies are emailed when it
     * is saved (step 2d): GST reaches every running vacancy; the Salary trial limit is used only for new vacancies, so
     * it reaches none and emails nobody. Settings have no money block and no credits already made.
     */
    @Test
    void preview_saysWhichRunningVacanciesTheChangeReaches_andWhetherTheirCompaniesAreEmailed() {
        LocalDate from = today().plusDays(3);

        ChangeImpactView gst = service.preview(change(PayrollSettingKey.GST_PERCENT, "20", from, null)).impact();
        ChangeImpactView trial = service.preview(change(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "3", from, null))
                .impact();

        assertThat(gst.countedOn()).isEqualTo(from);
        assertThat(gst.scope()).isEqualTo("Every running vacancy");
        assertThat(gst.companiesNotified()).isTrue();
        assertThat(gst.companies()).isLessThanOrEqualTo(gst.vacancies());
        assertThat(gst.topCompanies()).hasSizeLessThanOrEqualTo(10);
        assertThat(gst.notes()).containsExactly("Counts are the vacancies published and running on or after "
                + PayText.date(from) + " and the workers assigned to them today.", SettingImpactScope.ALL.caveat());
        assertThat(gst.statutoryMoney()).isNull();
        assertThat(gst.minimumWageMoney()).isNull();
        assertThat(gst.alreadyCredited()).isNull();

        assertThat(trial.countedOn()).isEqualTo(from);
        assertThat(trial.scope()).isEqualTo(SettingImpactScope.NONE.text());
        assertThat(trial.vacancies()).isZero();
        assertThat(trial.workers()).isZero();
        assertThat(trial.companies()).isZero();
        assertThat(trial.topCompanies()).isEmpty();
        assertThat(trial.companiesNotified()).isFalse();
        assertThat(trial.notes()).containsExactly(SettingImpactScope.NONE.caveat());
    }

    // ============================================================================================== change notices

    /**
     * Scheduling a change of a setting that reaches running vacancies publishes {@link PayrollChangeSavedEvent} naming
     * the saved row, so their companies are emailed once it commits (step 2d); cancelling it publishes
     * {@link PayrollChangeWithdrawnEvent} naming the same row. A preview and a refused change publish nothing.
     */
    @Test
    void scheduleAndCancel_ofASettingThatReachesRunningVacancies_publishTheChangeNoticeEvents() {
        LocalDate from = today().plusDays(3);
        service.preview(change(PayrollSettingKey.GST_PERCENT, "20", from, null));
        refused(change(PayrollSettingKey.GST_PERCENT, "20", today(), REASON));
        assertThat(events.stream(PayrollChangeSavedEvent.class)).as("a preview and a refused change").isEmpty();

        UUID id = schedule(PayrollSettingKey.GST_PERCENT, "20", from).setting().upcoming().get(0).id();

        assertThat(events.stream(PayrollChangeSavedEvent.class))
                .containsExactly(new PayrollChangeSavedEvent(ChangeSourceKind.PAYROLL_SETTING, id));
        assertThat(events.stream(PayrollChangeWithdrawnEvent.class)).isEmpty();

        service.cancel(id);

        assertThat(events.stream(PayrollChangeWithdrawnEvent.class))
                .containsExactly(new PayrollChangeWithdrawnEvent(ChangeSourceKind.PAYROLL_SETTING, id));
        assertThat(events.stream(PayrollChangeSavedEvent.class)).as("nothing more").hasSize(1);
    }

    /**
     * A setting used only for new Pay Structures, new vacancies or internal checks reaches no running vacancy:
     * scheduling and cancelling a change of it publish nothing, so no company is emailed.
     */
    @Test
    void scheduleAndCancel_ofASettingThatReachesNoRunningVacancy_publishNothing() {
        UUID id = schedule(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "3", today().plusDays(3)).setting().upcoming()
                .get(0).id();
        service.cancel(id);

        assertThat(events.stream(PayrollChangeSavedEvent.class)).isEmpty();
        assertThat(events.stream(PayrollChangeWithdrawnEvent.class)).isEmpty();
    }

    // ============================================================================================== lookups

    @Test
    void theLookup_throwsTheOldNotConfiguredError_beforeAnyValue() {
        LocalDate before = LocalDate.of(2025, 12, 31);

        assertThatThrownBy(() -> lookup.getNumber(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, before))
                .isInstanceOf(PayrollRateNotConfiguredException.class)
                .hasMessageContaining("NORMAL_WORKING_DAY_HOURS").hasMessageContaining("Normal working-day hours");
        assertThatThrownBy(() -> lookup.getNightShiftWindow(before)).isInstanceOf(PayrollRateNotConfiguredException.class);
        assertThat(lookup.getNumber(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, null)).as("null date = today")
                .isEqualByComparingTo("2");
    }
}
