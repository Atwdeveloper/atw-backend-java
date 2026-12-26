package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeSavedEvent;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeWithdrawnEvent;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link StatutoryService} against the real database: the V68 seeds, the queries, the saves and the unique index.
 * {@code @Transactional}: every test rolls back, so the seeds are all each test sees and nothing leaks into the
 * shared test database. That also holds for a late notice (step 2a-3): its {@link StatutoryLateNoticeSavedEvent} is
 * recorded here ({@code @RecordApplicationEvents}), but the save never commits, so payroll's after-commit listener never
 * runs an arrears pass on the law the other tests share. The same goes for the change-notice events of step 2d: no
 * company is ever emailed from here.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RecordApplicationEvents
class StatutoryServiceIntegrationTest {

    /** How the statutory texts write a date ({@code 01-Jan-2026}). */
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);
    /** The arrow the late-notice texts put between an old and a new rate. */
    private static final String ARROW = "\u2192";

    @Autowired
    private StatutoryService service;
    @Autowired
    private Clock clock;
    @Autowired
    private ApplicationEvents events;

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private StatutoryCategoryView category(String code, LocalDate asOf) {
        return service.listCategories(asOf).stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    private StatutoryCategoryView epf() {
        return category("EPF", null);
    }

    private static List<StatutorySnapshot.Row> rows(StatutoryVersionView version) {
        return version.rows().stream().map(r -> new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(),
                r.reportField(), r.active(), r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(),
                r.rounding())).toList();
    }

    /** The rows with the one called {@code name} changed. */
    private static List<StatutorySnapshot.Row> change(List<StatutorySnapshot.Row> rows, String name,
                                                      UnaryOperator<StatutorySnapshot.Row> edit) {
        List<StatutorySnapshot.Row> result = new ArrayList<>();
        for (StatutorySnapshot.Row r : rows) {
            result.add(r.name().equals(name) ? edit.apply(r) : r);
        }
        return result;
    }

    private static StatutorySnapshot.Row rate(StatutorySnapshot.Row r, String rate) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                new BigDecimal(rate), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row off(StatutorySnapshot.Row r) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), false,
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row named(StatutorySnapshot.Row r, String name) {
        return new StatutorySnapshot.Row(r.componentId(), name, r.paidBy(), r.reportField(), r.active(),
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row paidBy(StatutorySnapshot.Row r, PaidBy paidBy) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), paidBy, r.reportField(), r.active(),
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row ceiling(StatutorySnapshot.Row r, String wageCeiling) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                r.ratePercent(), new BigDecimal(wageCeiling), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row reportField(StatutorySnapshot.Row r, String reportField) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), reportField, r.active(),
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static String date(LocalDate date) {
        return DAY.format(date);
    }

    /** The warning when a later live version is already saved after {@code later}'s date. */
    private static String laterChange(LocalDate later) {
        return "A later change from " + date(later) + " is already scheduled. It was made from the older values, so "
                + "check that it still has the right numbers.";
    }

    private static StatutoryProposal proposal(StatutoryVersionView basis, LocalDate date, boolean lateNotice,
                                              List<StatutorySnapshot.Row> rows) {
        return new StatutoryProposal(date, lateNotice, "Integration test change", new StatutorySnapshot(
                basis.categoryActive(), basis.eligibilityRule(), basis.wageLimit(), basis.eligibilityPeriod(),
                basis.applyFiftyPercentRule(), rows));
    }

    private static StatutoryProposal newCategoryVersion(LocalDate date, StatutorySnapshot.Row... rows) {
        return new StatutoryProposal(date, false, "State notification", new StatutorySnapshot(true,
                EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, false, List.of(rows)));
    }

    private static StatutorySnapshot.Row newRow(String name, PaidBy paidBy, String rate) {
        return new StatutorySnapshot.Row(null, name, paidBy, "Not in any file", true, new BigDecimal(rate), null, null,
                null, StatutoryRounding.UP);
    }

    private static List<String> fields(Throwable ex) {
        return ((BusinessRuleException) ex).getFieldErrors().stream().map(ApiError.FieldError::field).toList();
    }

    private static StatutoryRowView rowNamed(StatutoryVersionView version, String name) {
        return version.rows().stream().filter(r -> r.name().equals(name)).findFirst().orElseThrow();
    }

    // ================================================================================================ seeds

    @Test
    void theStartingDataIsSeeded_withTheSpecRates() {
        List<StatutoryCategoryView> all = service.listCategories(LocalDate.of(2026, 6, 1));
        assertThat(all).extracting(StatutoryCategoryView::code).containsSubsequence("EPF", "ESIC", "GRATUITY");

        StatutoryVersionView epf = category("EPF", LocalDate.of(2026, 6, 1)).inForce();
        assertThat(epf.effectiveFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(epf.eligibilityRule()).isEqualTo(EligibilityRule.EVERYONE);
        assertThat(epf.applyFiftyPercentRule()).isTrue();
        assertThat(epf.createdBy()).isEqualTo(ActorRef.SYSTEM);
        assertThat(epf.rows()).extracting(StatutoryRowView::name)
                .containsExactly("Employee PF", "Employer EPF", "Employer EPS", "EDLI", "Admin Charges");
        assertThat(epf.rows()).extracting(StatutoryRowView::ratePercent).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("12"), new BigDecimal("3.67"), new BigDecimal("8.33"),
                        new BigDecimal("0.5"), new BigDecimal("0.5"));
        StatutoryRowView employeePf = rowNamed(epf, "Employee PF");
        assertThat(employeePf.paidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(employeePf.wageCeiling()).isEqualByComparingTo("15000");
        StatutoryRowView eps = rowNamed(epf, "Employer EPS");
        assertThat(eps.stopAtAge()).isEqualTo(58);
        assertThat(eps.moveToComponentId()).isEqualTo(rowNamed(epf, "Employer EPF").componentId());
        assertThat(eps.moveToName()).isEqualTo("Employer EPF");

        StatutoryVersionView esic = category("ESIC", LocalDate.of(2026, 6, 1)).inForce();
        assertThat(esic.eligibilityRule()).isEqualTo(EligibilityRule.WAGE_LIMIT);
        assertThat(esic.wageLimit()).isEqualByComparingTo("21000");
        assertThat(esic.eligibilityPeriod()).isEqualTo(EligibilityPeriod.HALF_YEAR);
        assertThat(rowNamed(esic, "Employee ESIC").ratePercent()).isEqualByComparingTo("0.75");
        assertThat(rowNamed(esic, "Employer ESIC").ratePercent()).isEqualByComparingTo("3.25");

        StatutoryVersionView gratuity = category("GRATUITY", LocalDate.of(2026, 6, 1)).inForce();
        assertThat(rowNamed(gratuity, "Gratuity").ratePercent()).isEqualByComparingTo("4.81");
        assertThat(rowNamed(gratuity, "Gratuity").paidBy()).isEqualTo(PaidBy.COMPANY);
    }

    // ================================================================================================ change from a date

    @Test
    void aFutureChange_isSaved_keepsTheRowIdentities_andShowsAsUpcoming() {
        StatutoryCategoryView epf = epf();
        StatutoryVersionView current = epf.inForce();
        LocalDate date = today().plusDays(30);

        StatutoryChangeResult result = service.changeFromDate(epf.id(),
                proposal(current, date, false, change(rows(current), "EDLI", r -> rate(r, "0.75"))));

        assertThat(result.warnings()).isEmpty();
        assertThat(result.version().effectiveFrom()).isEqualTo(date);
        assertThat(result.version().status()).isEqualTo(StatutoryVersionStatus.ACTIVE);
        assertThat(rowNamed(result.version(), "EDLI").ratePercent()).isEqualByComparingTo("0.75");
        assertThat(result.version().rows()).extracting(StatutoryRowView::componentId)
                .containsExactlyElementsOf(current.rows().stream().map(StatutoryRowView::componentId).toList());
        assertThat(rowNamed(result.version(), "Employer EPS").moveToName()).isEqualTo("Employer EPF");

        StatutoryCategoryView now = epf();
        assertThat(now.inForce().id()).isEqualTo(current.id());
        assertThat(now.upcoming()).extracting(StatutoryVersionView::id).containsExactly(result.version().id());
        assertThat(category("EPF", date).inForce().id()).isEqualTo(result.version().id());
        assertThat(service.history(epf.id()).getFirst().id()).isEqualTo(result.version().id());
    }

    @Test
    void today_withoutLateNotice_isRefused() {
        StatutoryCategoryView epf = epf();

        assertThatThrownBy(() -> service.changeFromDate(epf.id(),
                proposal(epf.inForce(), today(), false, rows(epf.inForce()))))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).containsExactly("effectiveFrom"));
    }

    @Test
    void aLateNotice_savesABackDatedVersion_withTheArrearsWarning() {
        StatutoryCategoryView epf = epf();
        LocalDate date = today().minusDays(1);

        StatutoryChangeResult result = service.changeFromDate(epf.id(),
                proposal(epf.inForce(), date, true, change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.75"))));

        assertThat(result.version().lateNotice()).isTrue();
        assertThat(result.warnings()).anyMatch(w -> w.contains("arrears"));
        assertThat(epf().inForce().id()).isEqualTo(result.version().id());
    }

    @Test
    void aPaidByChange_isSaved_withAWarning() {
        StatutoryCategoryView epf = epf();

        StatutoryChangeResult result = service.changeFromDate(epf.id(), proposal(epf.inForce(), today().plusDays(30),
                false, change(rows(epf.inForce()), "EDLI", r -> paidBy(r, PaidBy.WORKER))));

        assertThat(rowNamed(result.version(), "EDLI").paidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(result.warnings()).singleElement().asString().contains("\"EDLI\" is paid by the worker");
    }

    @Test
    void aRowNameUsedByAnotherCategory_isRefused() {
        StatutoryCategoryView epf = epf();

        assertThatThrownBy(() -> service.changeFromDate(epf.id(), proposal(epf.inForce(), today().plusDays(30), false,
                change(rows(epf.inForce()), "EDLI", r -> named(r, "employee esic")))))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).containsExactly("rows[3].name"))
                .hasMessageContaining("already used by a row in ESIC");
    }

    @Test
    void leavingOutARow_isRefused() {
        StatutoryCategoryView epf = epf();
        List<StatutorySnapshot.Row> rows = new ArrayList<>(rows(epf.inForce()));
        rows.removeLast();

        assertThatThrownBy(() -> service.changeFromDate(epf.id(), proposal(epf.inForce(), today().plusDays(30), false, rows)))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).containsExactly("rows"));
    }

    @Test
    void severalProblems_comeBackTogether_withACountInTheMessage() {
        StatutoryCategoryView epf = epf();
        List<StatutorySnapshot.Row> rows = change(rows(epf.inForce()), "EDLI", r -> rate(r, "101"));

        assertThatThrownBy(() -> service.changeFromDate(epf.id(), proposal(epf.inForce(), today(), false, rows)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The change has 2 problems. Fix them and try again.")
                .satisfies(ex -> assertThat(fields(ex)).containsExactlyInAnyOrder("effectiveFrom", "rows[3].ratePercent"));
    }

    @Test
    void addingARow_createsANewIdentity_atTheEndOfTheList() {
        StatutoryCategoryView epf = epf();
        List<StatutorySnapshot.Row> rows = new ArrayList<>(rows(epf.inForce()));
        rows.add(newRow("PF Inspection Levy", PaidBy.COMPANY, "0.1"));
        LocalDate date = today().plusDays(30);

        StatutoryChangeResult result = service.changeFromDate(epf.id(), proposal(epf.inForce(), date, false, rows));

        StatutoryRowView added = result.version().rows().getLast();
        assertThat(added.name()).isEqualTo("PF Inspection Levy");
        assertThat(added.componentId()).isNotNull();
        assertThat(added.displayOrder()).isEqualTo(6);
        // The row exists from its date on only: the version in force today does not have it.
        assertThat(epf().inForce().rows()).extracting(StatutoryRowView::name).doesNotContain("PF Inspection Levy");
    }

    @Test
    void aChangeDatedBeforeALaterAddedRow_listsOnlyTheRowsOfItsOwnPeriod() {
        StatutoryCategoryView epf = epf();
        List<StatutorySnapshot.Row> withNewRow = new ArrayList<>(rows(epf.inForce()));
        withNewRow.add(newRow("PF Later Levy", PaidBy.COMPANY, "0.1"));
        StatutoryChangeResult later = service.changeFromDate(epf.id(),
                proposal(epf.inForce(), today().plusDays(60), false, withNewRow));
        StatutoryRowView laterRow = rowNamed(later.version(), "PF Later Levy");

        // A change dated before it lists only the rows in force then: saved, with the "later change" warning.
        StatutoryChangeResult earlier = service.changeFromDate(epf.id(), proposal(epf.inForce(), today().plusDays(30),
                false, change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.6"))));
        assertThat(earlier.warnings()).anyMatch(w -> w.contains("A later change from"));

        // Listing the later row in an earlier change would start it early: refused.
        List<StatutorySnapshot.Row> tooEarly = new ArrayList<>(rows(epf.inForce()));
        tooEarly.add(new StatutorySnapshot.Row(laterRow.componentId(), laterRow.name(), laterRow.paidBy(),
                laterRow.reportField(), true, laterRow.ratePercent(), null, null, null, laterRow.rounding()));
        assertThatThrownBy(() -> service.changeFromDate(epf.id(),
                proposal(epf.inForce(), today().plusDays(20), false, tooEarly)))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).containsExactly("rows[5].componentId"));
    }

    @Test
    void submittingTheSameValues_savesButWarnsThatNothingChanges() {
        StatutoryCategoryView epf = epf();

        StatutoryChangeResult result = service.changeFromDate(epf.id(),
                proposal(epf.inForce(), today().plusDays(30), false, rows(epf.inForce())));

        assertThat(result.warnings()).singleElement().asString().contains("Nothing changes");
    }

    @Test
    void aSecondVersionOnTheSameDate_isRefused() {
        StatutoryCategoryView epf = epf();
        LocalDate date = today().plusDays(30);
        service.changeFromDate(epf.id(), proposal(epf.inForce(), date, false, change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.6"))));

        assertThatThrownBy(() -> service.changeFromDate(epf.id(),
                proposal(epf.inForce(), date, false, change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.7")))))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).containsExactly("effectiveFrom"));
    }

    // ================================================================================================ late notice

    /**
     * A late notice that changes only a rate (step 2a-3, plan AT-9): the warning says which credits get arrears,
     * from the notice's date to the day before the next live version, and the rate change, old to new, each rate with
     * at least 2 decimals. It comes first, before the warning about that later version. The preview runs the same
     * checks, so it warns exactly as the save does.
     */
    @Test
    void aRateOnlyLateNotice_warnsWhichCreditsGetArrears_andThePreviewWarnsTheSame() {
        LocalDate x = today().minusDays(10);
        LocalDate next = x.plusDays(7);
        StatutoryCategoryView esic = category("ESIC", x);
        StatutoryVersionView before = esic.inForce();
        assertThat(rowNamed(before, "Employee ESIC").ratePercent()).isEqualByComparingTo("0.75");
        service.changeFromDate(esic.id(), proposal(before, next, true, rows(before)));
        StatutoryProposal notice = proposal(before, x, true,
                change(rows(before), "Employee ESIC", r -> rate(r, "1")));

        StatutoryPreviewView preview = service.preview(esic.id(), notice, null);
        StatutoryChangeResult saved = service.changeFromDate(esic.id(), notice);

        assertThat(saved.warnings().get(0)).isEqualTo("Back-dated change (late government notice): credits already "
                + "made from " + date(x) + " to " + date(next.minusDays(1)) + " get arrears for the rate change "
                + "(Employee ESIC 0.75% " + ARROW + " 1.00%), one correction credit per credit, paid in the first "
                + "month that isn't released. Payroll posts them right after you save and checks again every night.");
        assertThat(saved.warnings()).contains(laterChange(next));
        assertThat(preview.warnings()).as("the preview warns exactly as the save").isEqualTo(saved.warnings());
    }

    /** With no live version after it, a late notice's range has no end: every credit from its date. */
    @Test
    void aLateNoticeWithNoLaterVersion_coversEveryCreditFromItsDate() {
        StatutoryCategoryView epf = epf();
        LocalDate date = today().minusDays(1);
        assertThat(service.history(epf.id())).as("no live EPF version after %s", date)
                .noneMatch(v -> v.status() == StatutoryVersionStatus.ACTIVE && v.effectiveFrom().isAfter(date));

        StatutoryChangeResult saved = service.changeFromDate(epf.id(),
                proposal(epf.inForce(), date, true, change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.75"))));

        assertThat(saved.warnings()).containsExactly("Back-dated change (late government notice): credits already "
                + "made from " + date(date) + " get arrears for the rate change (EDLI 0.50% " + ARROW + " 0.75%), one "
                + "correction credit per credit, paid in the first month that isn't released. Payroll posts them right "
                + "after you save and checks again every night.");
    }

    /**
     * A late notice that changes more than a rate (here Employee PF's wage ceiling) gets no automatic arrears: the
     * warning names what else changed and says the credits of its range are settled by hand. The preview says the
     * same.
     */
    @Test
    void aLateNoticeThatChangesAWageCeiling_warnsItIsSettledByHand_andThePreviewWarnsTheSame() {
        LocalDate x = today().minusDays(10);
        LocalDate next = x.plusDays(7);
        StatutoryCategoryView epf = category("EPF", x);
        StatutoryVersionView before = epf.inForce();
        service.changeFromDate(epf.id(), proposal(before, next, true, rows(before)));
        StatutoryProposal notice = proposal(before, x, true,
                change(rows(before), "Employee PF", r -> ceiling(r, "21000")));

        StatutoryPreviewView preview = service.preview(epf.id(), notice, null);
        StatutoryChangeResult saved = service.changeFromDate(epf.id(), notice);

        assertThat(saved.warnings().get(0)).isEqualTo("Back-dated change (late government notice) that isn't only a "
                + "rate change (the wage ceiling of Employee PF changed): payroll works out no arrears for credits "
                + "already made from " + date(x) + " to " + date(next.minusDays(1)) + ". Settle what they owe by hand "
                + "(CA list item 16).");
        assertThat(preview.warnings()).as("the preview warns exactly as the save").isEqualTo(saved.warnings());
    }

    /**
     * A late notice that only renames a row and changes a report field changes no credit, and says so; a rename is
     * still a change, so there is no "nothing changes" warning. The preview says the same.
     */
    @Test
    void aLateNoticeThatOnlyRenamesARowOrChangesAReportField_changesNoCredit() {
        LocalDate x = today().minusDays(10);
        StatutoryCategoryView epf = category("EPF", x);
        StatutoryVersionView before = epf.inForce();
        List<StatutorySnapshot.Row> rows = change(change(rows(before), "EDLI", r -> named(r, "EDLI Insurance")),
                "Admin Charges", r -> reportField(r, "ECR file: admin charges (test)"));
        StatutoryProposal notice = proposal(before, x, true, rows);

        StatutoryPreviewView preview = service.preview(epf.id(), notice, null);
        StatutoryChangeResult saved = service.changeFromDate(epf.id(), notice);

        assertThat(saved.warnings().get(0)).isEqualTo("Back-dated change (late government notice): only names or "
                + "report fields change, so no credit already made changes.");
        assertThat(saved.warnings()).noneMatch(w -> w.startsWith("Nothing changes"));
        assertThat(preview.changes()).contains("Renamed: EDLI " + ARROW + " EDLI Insurance.");
        assertThat(preview.warnings()).as("the preview warns exactly as the save").isEqualTo(saved.warnings());
    }

    /**
     * Only saving a late notice publishes {@link StatutoryLateNoticeSavedEvent} (plan AT-5), once, naming the saved
     * version: a change from a future date, the preview of a late notice, a new category back-dated as a late notice
     * (it starts OFF in every Pay Structure, so no credit changes) and a late notice the checks refuse publish nothing.
     */
    @Test
    void onlySavingALateNotice_publishesItsEvent_namingTheSavedVersion() {
        StatutoryCategoryView epf = epf();
        StatutoryVersionView current = epf.inForce();
        LocalDate past = today().minusDays(10);
        StatutoryProposal lateNotice = proposal(current, past, true,
                change(rows(current), "EDLI", r -> rate(r, "0.75")));

        service.changeFromDate(epf.id(), proposal(current, today().plusDays(30), false,
                change(rows(current), "EDLI", r -> rate(r, "0.6"))));
        service.preview(epf.id(), lateNotice, null);
        service.createCategory(new CreateStatutoryCategoryCommand("LATE_TEST", "Late Category Test",
                new StatutoryProposal(past, true, "State notification received late", new StatutorySnapshot(true,
                        EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, false,
                        List.of(newRow("Late Test Row", PaidBy.COMPANY, "1"))))));
        assertThat(events.stream(StatutoryLateNoticeSavedEvent.class)).as("a future change, a preview, a new category")
                .isEmpty();

        StatutoryChangeResult saved = service.changeFromDate(epf.id(), lateNotice);

        assertThat(events.stream(StatutoryLateNoticeSavedEvent.class)).singleElement()
                .extracting(StatutoryLateNoticeSavedEvent::statutoryCategoryVersionId)
                .isEqualTo(saved.version().id());
        assertThatThrownBy(() -> service.changeFromDate(epf.id(), proposal(current, today().plusDays(5), true,
                rows(current))))
                .as("a late notice for a date still ahead is refused")
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).contains("lateNotice"));
        assertThat(events.stream(StatutoryLateNoticeSavedEvent.class)).as("nothing more").hasSize(1);
    }

    /**
     * Every save of a change, from a future date or as a late notice, publishes {@link PayrollChangeSavedEvent} naming
     * the saved version, so the companies it reaches are emailed once it commits (step 2d); cancelling a change still
     * ahead publishes {@link PayrollChangeWithdrawnEvent} naming it. A preview, a new category (it starts OFF in every
     * Pay Structure, so it reaches no vacancy) and a refused save publish neither.
     */
    @Test
    void savingAndCancellingAChange_publishTheChangeNoticeEvents() {
        StatutoryCategoryView epf = epf();
        StatutoryVersionView current = epf.inForce();
        StatutoryProposal ahead = proposal(current, today().plusDays(30), false,
                change(rows(current), "EDLI", r -> rate(r, "0.6")));

        service.preview(epf.id(), ahead, null);
        service.createCategory(new CreateStatutoryCategoryCommand("NOTICE_TEST", "Notice Category Test",
                newCategoryVersion(today().plusDays(10), newRow("Notice Test Row", PaidBy.COMPANY, "1"))));
        assertThatThrownBy(() -> service.changeFromDate(epf.id(), proposal(current, today(), false, rows(current))))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(events.stream(PayrollChangeSavedEvent.class)).as("a preview, a new category, a refused save")
                .isEmpty();

        StatutoryChangeResult future = service.changeFromDate(epf.id(), ahead);
        StatutoryChangeResult late = service.changeFromDate(epf.id(), proposal(current, today().minusDays(10), true,
                change(rows(current), "EDLI", r -> rate(r, "0.75"))));

        assertThat(events.stream(PayrollChangeSavedEvent.class)).containsExactly(
                new PayrollChangeSavedEvent(ChangeSourceKind.STATUTORY_VERSION, future.version().id()),
                new PayrollChangeSavedEvent(ChangeSourceKind.STATUTORY_VERSION, late.version().id()));
        assertThat(events.stream(PayrollChangeWithdrawnEvent.class)).isEmpty();

        service.cancelFutureVersion(epf.id(), future.version().id());

        assertThat(events.stream(PayrollChangeWithdrawnEvent.class)).containsExactly(
                new PayrollChangeWithdrawnEvent(ChangeSourceKind.STATUTORY_VERSION, future.version().id()));
        assertThat(events.stream(PayrollChangeSavedEvent.class)).as("nothing more").hasSize(2);
    }

    // ================================================================================================ cancel

    @Test
    void aFutureChange_canBeCancelled_andItsDateIsFreeAgain() {
        StatutoryCategoryView epf = epf();
        LocalDate date = today().plusDays(60);
        StatutoryChangeResult created = service.changeFromDate(epf.id(),
                proposal(epf.inForce(), date, false, change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.6"))));

        StatutoryChangeResult cancelled = service.cancelFutureVersion(epf.id(), created.version().id());

        assertThat(cancelled.version().status()).isEqualTo(StatutoryVersionStatus.CANCELLED);
        assertThat(epf().upcoming()).extracting(StatutoryVersionView::id).doesNotContain(created.version().id());
        assertThat(service.history(epf.id())).filteredOn(v -> v.id().equals(created.version().id()))
                .singleElement().extracting(StatutoryVersionView::status).isEqualTo(StatutoryVersionStatus.CANCELLED);

        StatutoryChangeResult again = service.changeFromDate(epf.id(),
                proposal(epf.inForce(), date, false, change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.6"))));
        assertThat(again.version().effectiveFrom()).isEqualTo(date);
    }

    @Test
    void cancellingWarnsAboutALaterChange() {
        StatutoryCategoryView epf = epf();
        StatutoryChangeResult first = service.changeFromDate(epf.id(), proposal(epf.inForce(), today().plusDays(30), false,
                change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.6"))));
        service.changeFromDate(epf.id(), proposal(epf.inForce(), today().plusDays(90), false,
                change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.7"))));

        StatutoryChangeResult cancelled = service.cancelFutureVersion(epf.id(), first.version().id());

        assertThat(cancelled.warnings()).singleElement().asString().contains("The later change from");
    }

    @Test
    void theVersionInForce_cantBeCancelled() {
        StatutoryCategoryView epf = epf();

        assertThatThrownBy(() -> service.cancelFutureVersion(epf.id(), epf.inForce().id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("in force since 01-Jan-2026");
    }

    @Test
    void anAlreadyCancelledChange_cantBeCancelledAgain() {
        StatutoryCategoryView epf = epf();
        StatutoryChangeResult created = service.changeFromDate(epf.id(), proposal(epf.inForce(), today().plusDays(30),
                false, change(rows(epf.inForce()), "EDLI", r -> rate(r, "0.6"))));
        service.cancelFutureVersion(epf.id(), created.version().id());

        assertThatThrownBy(() -> service.cancelFutureVersion(epf.id(), created.version().id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already cancelled");
    }

    @Test
    void aVersionOfAnotherCategory_isNotFound() {
        StatutoryCategoryView epf = epf();
        StatutoryCategoryView esic = category("ESIC", null);

        assertThatThrownBy(() -> service.cancelFutureVersion(esic.id(), epf.inForce().id()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aCategorysOnlyVersion_cantBeCancelled_evenInTheFuture() {
        StatutoryChangeResult created = service.createCategory(new CreateStatutoryCategoryCommand("ONLY_TEST",
                "Only Version Test", newCategoryVersion(today().plusDays(10), newRow("Only Test Row", PaidBy.COMPANY, "1"))));

        assertThatThrownBy(() -> service.cancelFutureVersion(created.categoryId(), created.version().id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("only version");
    }

    // ================================================================================================ new category

    @Test
    void aNewCategory_isCreatedWithItsRows_atTheEndOfTheTabs() {
        LocalDate date = today().plusDays(10);

        StatutoryChangeResult result = service.createCategory(new CreateStatutoryCategoryCommand("LWF_TEST",
                "Labour Welfare Fund Test", newCategoryVersion(date,
                newRow("LWF Test Worker Share", PaidBy.WORKER, "0.2"),
                newRow("LWF Test Company Share", PaidBy.COMPANY, "0.4"))));

        assertThat(result.categoryCode()).isEqualTo("LWF_TEST");
        assertThat(result.version().rows()).extracting(StatutoryRowView::displayOrder).containsExactly(1, 2);
        StatutoryCategoryView created = category("LWF_TEST", date);
        assertThat(created.displayOrder()).isGreaterThan(category("GRATUITY", null).displayOrder());
        assertThat(created.inForce().id()).isEqualTo(result.version().id());
        // Before its date it has no version in force, only the upcoming one.
        StatutoryCategoryView now = category("LWF_TEST", null);
        assertThat(now.inForce()).isNull();
        assertThat(now.upcoming()).hasSize(1);
    }

    @Test
    void aNewCategory_withAUsedCodeNameOrRowName_isRefused() {
        CreateStatutoryCategoryCommand command = new CreateStatutoryCategoryCommand("EPF", " e s i c ",
                newCategoryVersion(today().plusDays(10), newRow("edli", PaidBy.COMPANY, "1")));

        assertThatThrownBy(() -> service.createCategory(command))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).containsExactlyInAnyOrder("code", "name", "rows[0].name"));
    }

    @Test
    void aNewCategory_withABadCode_isRefused() {
        CreateStatutoryCategoryCommand command = new CreateStatutoryCategoryCommand("lwf-test", "Bad Code Test",
                newCategoryVersion(today().plusDays(10), newRow("Bad Code Row", PaidBy.COMPANY, "1")));

        assertThatThrownBy(() -> service.createCategory(command))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).containsExactly("code"));
    }

    // ================================================================================================ preview

    @Test
    void thePreview_listsTheChange_andTheMoney_butSavesNothing() {
        StatutoryCategoryView epf = epf();
        int versionsBefore = service.history(epf.id()).size();

        StatutoryPreviewView preview = service.preview(epf.id(), proposal(epf.inForce(), today().plusDays(30), false,
                change(rows(epf.inForce()), "Admin Charges", StatutoryServiceIntegrationTest::off)), null);

        assertThat(preview.changes()).containsExactly("Admin Charges is switched off.");
        assertThat(preview.warnings()).isEmpty();
        assertThat(preview.sample().monthlyBase()).isEqualByComparingTo("10000");
        assertThat(preview.sample().companyCostBefore()).isEqualByComparingTo("1300");
        assertThat(preview.sample().companyCostAfter()).isEqualByComparingTo("1250");
        assertThat(preview.sample().workerDeductionAfter()).isEqualByComparingTo("1200");
        assertThat(service.history(epf.id())).hasSize(versionsBefore);
    }

    /**
     * The preview also says who and what the change touches (step 2d): the running vacancies with EPF switched on from
     * its date, counted; the companies are emailed when it is saved; last month's money, where only EDLI changes, so
     * the workers' deductions don't move and the companies' cost can only rise; and for a late notice the credits
     * already made from its date to today (a change from a future date has none yet). Credits made by this test's own
     * data are checked in {@code ChangeImpactServiceIntegrationTest}.
     */
    @Test
    void thePreview_saysWhoAndWhatTheChangeTouches() {
        StatutoryCategoryView epf = epf();
        StatutoryVersionView current = epf.inForce();
        LocalDate future = today().plusDays(30);
        LocalDate past = today().minusDays(10);

        ChangeImpactView ahead = service.preview(epf.id(), proposal(current, future, false,
                change(rows(current), "EDLI", r -> rate(r, "0.6"))), null).impact();
        ChangeImpactView late = service.preview(epf.id(), proposal(current, past, true,
                change(rows(current), "EDLI", r -> rate(r, "0.75"))), null).impact();

        assertThat(ahead.countedOn()).isEqualTo(future);
        assertThat(ahead.scope()).isEqualTo("Running vacancies whose Pay Structure and designation have EPF switched"
                + " on");
        assertThat(ahead.companiesNotified()).isTrue();
        assertThat(ahead.companies()).isLessThanOrEqualTo(ahead.vacancies());
        assertThat(ahead.topCompanies()).hasSizeLessThanOrEqualTo(10);
        assertThat(ahead.minimumWageMoney()).isNull();
        assertThat(ahead.alreadyCredited()).as("a change from a future date").isNull();
        assertThat(ahead.statutoryMoney()).satisfies(money -> {
            YearMonth lastMonth = YearMonth.now(clock).minusMonths(1);
            assertThat(money.basedOn()).isEqualTo(lastMonth);
            assertThat(money.from()).isEqualTo(lastMonth.atDay(1));
            assertThat(money.to()).isEqualTo(lastMonth.atEndOfMonth());
            assertThat(money.workerDeductionChange()).isEqualByComparingTo("0");
            assertThat(money.companyCostChange()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
            assertThat(money.notEstimated()).isEmpty();
        });
        assertThat(ahead.notes()).hasSize(2);

        assertThat(late.countedOn()).isEqualTo(past);
        assertThat(late.alreadyCredited()).isNotNull().satisfies(credited -> {
            assertThat(credited.from()).isEqualTo(past);
            assertThat(credited.to()).isEqualTo(today());
            assertThat(credited.text()).contains(" already made for ")
                    .contains(", from " + date(past) + " to " + date(today()) + ", ");
        });
    }

    @Test
    void thePreview_runsTheSameChecksAsSave() {
        StatutoryCategoryView epf = epf();

        assertThatThrownBy(() -> service.preview(epf.id(), proposal(epf.inForce(), today(), false, rows(epf.inForce())), null))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> assertThat(fields(ex)).containsExactly("effectiveFrom"));
    }

    @Test
    void thePreview_refusesASampleBaseOfZero() {
        StatutoryCategoryView epf = epf();

        assertThatThrownBy(() -> service.preview(epf.id(),
                proposal(epf.inForce(), today().plusDays(30), false, rows(epf.inForce())), BigDecimal.ZERO))
                .isInstanceOf(ValidationException.class);
    }

    // ================================================================================================ not found

    @Test
    void anUnknownCategory_isNotFound() {
        UUID unknown = UUID.randomUUID();

        assertThatThrownBy(() -> service.history(unknown)).isInstanceOf(ResourceNotFoundException.class);
    }
}
