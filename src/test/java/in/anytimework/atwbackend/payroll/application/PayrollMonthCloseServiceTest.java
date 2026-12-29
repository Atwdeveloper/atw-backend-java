package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.MonthReleaser.MonthReleaseOutcome;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.MonthOverviewRow;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.WorkerTotals;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.monthend.application.MonthEndRounder;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthRepository;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link PayrollMonthCloseService} after step 1i (plan §18 AJ-20, AR-4 to AR-7): "Release last
 * month" for one company (delegated to {@link MonthReleaser}) and for every company (each in its own transaction, a
 * failure reported per company), "Close fully" with every check of the build brief §2.2 in its order and with its
 * exact text (the company, the month ended by the IST clock, the month's lock, already fully closed, the billing day,
 * released first), the month view with its Pending / Released totals and actors, the month overview, and the challan
 * details. The release itself (the lock, the row, the bulk UPDATE) is {@link MonthReleaserTest}'s; the real SQL is the
 * integration tests'.
 */
class PayrollMonthCloseServiceTest {

    /** The application's clock zone (ClockConfig). */
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    /** 31 Dec 2026, 23:59:59 IST: December hasn't ended. */
    private static final Instant DEC_31_LAST_SECOND = Instant.parse("2026-12-31T18:29:59Z");
    /** 1 Jan 2027, 00:00 IST, though still 31 Dec in UTC: December has ended. */
    private static final Instant JAN_1_MIDNIGHT = Instant.parse("2026-12-31T18:30:00Z");
    /** 4 Jan 2027, 23:59:59 IST: the last second before December's billing day (the 5th). */
    private static final Instant JAN_4_LAST_SECOND = Instant.parse("2027-01-04T18:29:59Z");
    /** 5 Jan 2027, 00:00 IST: December's billing day has come. */
    private static final Instant JAN_5_MIDNIGHT = Instant.parse("2027-01-04T18:30:00Z");
    private static final Instant RELEASED_AT = Instant.parse("2027-01-02T05:00:00Z");

    private static final String NOT_ENDED = "December 2026 hasn't ended yet, so it can't be released or closed. It can be "
            + "released from 1 Jan 2027.";
    private static final String BEFORE_BILLING_DAY = "December 2026 can't be fully closed before its billing day, "
            + "5 Jan 2027: until then companies can still approve its attendance, and on billing day the system "
            + "approves what is left.";
    private static final String NOT_RELEASED = "December 2026 can't be fully closed yet: it hasn't been released. "
            + "Release it first (\"Release last month\"): that closes its earnings and releases its Salary pay.";

    private final PayrollMonthCloseRepository monthCloses = mock(PayrollMonthCloseRepository.class);
    private final PayrollCreditRepository payrollCredits = mock(PayrollCreditRepository.class);
    private final MonthReleaser releaser = mock(MonthReleaser.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final AdminActorLookupService adminActors = mock(AdminActorLookupService.class);
    private final PayrollSettingLookup settings = mock(PayrollSettingLookup.class);
    private final MonthEndRounder rounder = mock(MonthEndRounder.class);
    private final PayrollWorkerMonthRepository workerMonths = mock(PayrollWorkerMonthRepository.class);

    {
        // A month with no payable credit: nothing frozen, nothing posted (tests that check the freeze stub it).
        when(rounder.freeze(any(), any())).thenReturn(new MonthEndRounder.Result(0, 0, new BigDecimal("0.00"),
                new BigDecimal("0.000000")));
    }

    private final UUID companyId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();

    /** The service with "now" at {@code at} (IST, as the application's clock). */
    private PayrollMonthCloseService serviceAt(Instant at) {
        return new PayrollMonthCloseService(monthCloses, payrollCredits, releaser, companyLookup, adminActors,
                settings, rounder, workerMonths, Clock.fixed(at, IST));
    }

    private void stubCompanyExists() {
        when(companyLookup.exists(companyId)).thenReturn(true);
    }

    private void stubBillingDay(int day) {
        when(settings.getNumber(eq(PayrollSettingKey.BILLING_DAY), any())).thenReturn(BigDecimal.valueOf(day));
    }

    /** December's close row in {@code state}, found by the service and returned by its locked read. */
    private PayrollMonthClose existing(PayrollMonthCloseState state, UUID releasedBy) {
        PayrollMonthClose close = new PayrollMonthClose(companyId, DECEMBER);
        if (state != PayrollMonthCloseState.OPEN) {
            close.closeEarnings(RELEASED_AT, releasedBy);
        }
        if (state == PayrollMonthCloseState.FULLY_CLOSED) {
            close.closeFully(RELEASED_AT, releasedBy);
        }
        ReflectionTestUtils.setField(close, "id", UUID.randomUUID());
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, DEC_1)).thenReturn(Optional.of(close));
        when(monthCloses.findByIdForUpdate(close.getId())).thenReturn(Optional.of(close));
        when(monthCloses.save(close)).thenReturn(close);
        return close;
    }

    // ============================================================================================ get

    @Test
    void get_unknownCompany_is404() {
        when(companyLookup.exists(companyId)).thenReturn(false);

        assertThatThrownBy(() -> serviceAt(JAN_5_MIDNIGHT).get(companyId, DECEMBER))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Company not found");
        verifyNoInteractions(monthCloses, payrollCredits);
    }

    /** A month nobody released has no close row: it reads as OPEN, with what is Pending so far. */
    @Test
    void get_noCloseRowYet_isAVirtualOpenMonth_withItsPendingSoFar() {
        stubCompanyExists();
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, DEC_1)).thenReturn(Optional.empty());
        when(payrollCredits.sumByWorker(companyId, DEC_1, PayrollReportService.PAYABLE)).thenReturn(List.of(
                totals("100.004", "0", 3L), totals("50.001", "0", 2L)));

        PayrollMonthCloseView view = serviceAt(DEC_31_LAST_SECOND).get(companyId, DECEMBER);

        assertThat(view.id()).isNull();
        assertThat(view.companyId()).isEqualTo(companyId);
        assertThat(view.yearMonth()).isEqualTo(DECEMBER);
        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.OPEN);
        assertThat(view.earningsClosedAt()).isNull();
        assertThat(view.earningsClosedBy()).isNull();
        assertThat(view.fullyClosedAt()).isNull();
        assertThat(view.fullyClosedBy()).isNull();
        assertThat(view.pendingNet()).as("each worker rounded up first: 100.01 + 50.01")
                .isEqualByComparingTo("150.02");
        assertThat(view.releasedNet()).isEqualByComparingTo("0.00");
        assertThat(view.pendingCredits()).isEqualTo(5);
        assertThat(view.changed()).isFalse();
        assertThat(view.creditsReleased()).isZero();
        verifyNoInteractions(adminActors, releaser);
    }

    /**
     * The salary sheet's month-end rule per worker: 3 decimals first, so the leftovers of 6-decimal day lines don't
     * add a paisa (a ₹15,000 month summing to 15000.000008 shows 15,000.00), then up to the paisa.
     */
    @Test
    void get_eachWorkersTotal_isRoundedLikeTheSalarySheet_beforeTheyAreAdded() {
        stubCompanyExists();
        PayrollMonthClose close = existing(PayrollMonthCloseState.EARNINGS_CLOSED, adminId);
        when(adminActors.findNames(Set.of(adminId))).thenReturn(Map.of(adminId, "Asha Verma"));
        when(payrollCredits.sumByWorker(companyId, DEC_1, PayrollReportService.PAYABLE)).thenReturn(List.of(
                totals("0", "15000.000008", 0L), totals("0.0001", "1000.0051", 1L)));

        PayrollMonthCloseView view = serviceAt(JAN_5_MIDNIGHT).get(companyId, DECEMBER);

        assertThat(view.id()).isEqualTo(close.getId());
        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(view.releasedNet()).as("15000.00 + 1000.01").isEqualByComparingTo("16000.01");
        assertThat(view.pendingNet()).as("0.0001 is under half a tenth of a paisa").isEqualByComparingTo("0.00");
        assertThat(view.pendingCredits()).isEqualTo(1);
        assertThat(view.earningsClosedAt()).isEqualTo(RELEASED_AT);
        assertThat(view.earningsClosedBy()).isEqualTo(new ActorRef(adminId, "Asha Verma", ActorType.ADMIN));
        assertThat(view.fullyClosedAt()).isNull();
        assertThat(view.fullyClosedBy()).as("a step that didn't happen has no actor").isNull();
    }

    @Test
    void get_aMonthTheSystemReleased_showsTheSystem_andAnAdminWithoutAName_showsUnknownAdmin() {
        stubCompanyExists();
        PayrollMonthClose close = new PayrollMonthClose(companyId, DECEMBER);
        close.closeEarnings(RELEASED_AT, null);
        close.closeFully(JAN_5_MIDNIGHT, adminId);
        ReflectionTestUtils.setField(close, "id", UUID.randomUUID());
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, DEC_1)).thenReturn(Optional.of(close));
        when(adminActors.findNames(Set.of(adminId))).thenReturn(Map.of());

        PayrollMonthCloseView view = serviceAt(JAN_5_MIDNIGHT).get(companyId, DECEMBER);

        assertThat(view.earningsClosedBy()).isEqualTo(ActorRef.SYSTEM);
        assertThat(view.fullyClosedBy()).isEqualTo(new ActorRef(adminId, "Unknown admin", ActorType.ADMIN));
        assertThat(view.pendingNet()).isEqualByComparingTo("0.00");
        assertThat(view.releasedNet()).isEqualByComparingTo("0.00");
        verify(adminActors).findNames(Set.of(adminId));
    }

    @Test
    void get_anOpenRow_looksUpNoName() {
        stubCompanyExists();
        existing(PayrollMonthCloseState.OPEN, null);

        PayrollMonthCloseView view = serviceAt(JAN_5_MIDNIGHT).get(companyId, DECEMBER);

        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.OPEN);
        assertThat(view.id()).isNotNull();
        assertThat(view.earningsClosedBy()).isNull();
        verifyNoInteractions(adminActors);
    }

    // =================================================================================== closeEarnings

    @Test
    void closeEarnings_unknownCompany_is404_evenForAMonthThatHasntEnded() {
        when(companyLookup.exists(companyId)).thenReturn(false);

        assertThatThrownBy(() -> serviceAt(DEC_31_LAST_SECOND).closeEarnings(companyId, DECEMBER, adminId))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Company not found");
        verifyNoInteractions(releaser, monthCloses, payrollCredits);
    }

    @Test
    void closeEarnings_onTheMonthsLastSecondInIst_isRefusedWith422_andTouchesNothing() {
        stubCompanyExists();

        assertThatThrownBy(() -> serviceAt(DEC_31_LAST_SECOND).closeEarnings(companyId, DECEMBER, adminId))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage(NOT_ENDED);
        verifyNoInteractions(releaser, monthCloses, payrollCredits);
    }

    @Test
    void closeEarnings_ofAFutureMonth_namesTheDayItCanBeReleased() {
        stubCompanyExists();

        assertThatThrownBy(() -> serviceAt(DEC_31_LAST_SECOND).closeEarnings(companyId, YearMonth.of(2027, 3), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("March 2027 hasn't ended yet, so it can't be released or closed. It can be released from "
                        + "1 Apr 2027.");
    }

    /** From midnight IST the month has ended, though it is still its last day in UTC; the release is the releaser's. */
    @Test
    void closeEarnings_fromMidnightInIst_releasesTheMonthThroughTheReleaser_inTheCallersTransaction() {
        stubCompanyExists();
        PayrollMonthClose released = new PayrollMonthClose(companyId, DECEMBER);
        released.closeEarnings(JAN_1_MIDNIGHT, adminId);
        ReflectionTestUtils.setField(released, "id", UUID.randomUUID());
        when(releaser.release(companyId, DECEMBER, adminId)).thenReturn(new MonthReleaseOutcome(released, true, 7));
        when(adminActors.findNames(Set.of(adminId))).thenReturn(Map.of(adminId, "Asha Verma"));

        PayrollMonthCloseView view = serviceAt(JAN_1_MIDNIGHT).closeEarnings(companyId, DECEMBER, adminId);

        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(view.id()).isEqualTo(released.getId());
        assertThat(view.changed()).isTrue();
        assertThat(view.creditsReleased()).isEqualTo(7);
        assertThat(view.earningsClosedAt()).isEqualTo(JAN_1_MIDNIGHT);
        assertThat(view.earningsClosedBy().name()).isEqualTo("Asha Verma");
        verify(releaser, never()).releaseInNewTransaction(any(), any(), any());
    }

    @Test
    void closeEarnings_again_answersNothingChanged_withTheFirstReleasesActor() {
        stubCompanyExists();
        UUID firstAdmin = UUID.randomUUID();
        PayrollMonthClose released = new PayrollMonthClose(companyId, DECEMBER);
        released.closeEarnings(RELEASED_AT, firstAdmin);
        when(releaser.release(companyId, DECEMBER, adminId)).thenReturn(new MonthReleaseOutcome(released, false, 0));
        when(adminActors.findNames(Set.of(firstAdmin))).thenReturn(Map.of(firstAdmin, "First Admin"));

        PayrollMonthCloseView view = serviceAt(JAN_5_MIDNIGHT).closeEarnings(companyId, DECEMBER, adminId);

        assertThat(view.changed()).isFalse();
        assertThat(view.creditsReleased()).isZero();
        assertThat(view.earningsClosedAt()).isEqualTo(RELEASED_AT);
        assertThat(view.earningsClosedBy().id()).isEqualTo(firstAdmin);
    }

    // ===================================================================================== closeFully

    @Test
    void closeFully_unknownCompany_is404_beforeTheMonthCheck() {
        when(companyLookup.exists(companyId)).thenReturn(false);

        assertThatThrownBy(() -> serviceAt(DEC_31_LAST_SECOND).closeFully(companyId, DECEMBER, adminId))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Company not found");
        verifyNoInteractions(monthCloses, settings, releaser);
    }

    @Test
    void closeFully_ofAMonthThatHasntEnded_isRefused_beforeAnyLock() {
        stubCompanyExists();

        assertThatThrownBy(() -> serviceAt(DEC_31_LAST_SECOND).closeFully(companyId, DECEMBER, adminId))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_ENDED);
        verifyNoInteractions(monthCloses, settings, releaser, payrollCredits);
    }

    /** Brief §2.2 step 4 before step 5: closing a fully closed month again is fine even before its billing day. */
    @Test
    void closeFully_ofAFullyClosedMonth_answersNothingChanged_evenBeforeBillingDay_withoutReadingTheSetting() {
        stubCompanyExists();
        PayrollMonthClose close = existing(PayrollMonthCloseState.FULLY_CLOSED, adminId);

        PayrollMonthCloseView view = serviceAt(JAN_1_MIDNIGHT).closeFully(companyId, DECEMBER, UUID.randomUUID());

        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
        assertThat(view.changed()).isFalse();
        assertThat(view.creditsReleased()).isZero();
        assertThat(view.fullyClosedAt()).as("the first full close's time").isEqualTo(RELEASED_AT);
        assertThat(close.getFullyClosedByAdminId()).as("and its actor").isEqualTo(adminId);
        verifyNoInteractions(settings);
        verify(monthCloses, never()).save(any());
        verify(rounder, never()).freeze(any(), any());
    }

    @Test
    void closeFully_beforeTheBillingDay_isRefused_evenForAReleasedMonth() {
        stubCompanyExists();
        stubBillingDay(5);
        PayrollMonthClose close = existing(PayrollMonthCloseState.EARNINGS_CLOSED, adminId);

        assertThatThrownBy(() -> serviceAt(JAN_4_LAST_SECOND).closeFully(companyId, DECEMBER, adminId))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage(BEFORE_BILLING_DAY);
        assertThat(close.getState()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        verify(monthCloses, never()).save(any());
        verify(settings).getNumber(PayrollSettingKey.BILLING_DAY, LocalDate.of(2027, 1, 4));
    }

    /** The billing-day rule comes before the released-first rule: a month not released, before billing day. */
    @Test
    void closeFully_beforeTheBillingDay_ofAMonthNotReleased_namesTheBillingDay() {
        stubCompanyExists();
        stubBillingDay(5);
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, DEC_1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> serviceAt(JAN_4_LAST_SECOND).closeFully(companyId, DECEMBER, adminId))
                .isInstanceOf(BusinessRuleException.class).hasMessage(BEFORE_BILLING_DAY);
    }

    /** The billing day is the setting in force today (2 to 7): the month's billing date moves with it. */
    @ParameterizedTest
    @CsvSource({"2, 2027-01-01T18:29:59Z, 2 Jan 2027", "7, 2027-01-06T18:29:59Z, 7 Jan 2027"})
    void closeFully_theBillingDate_isTheNextMonthsBillingDaySetting(int billingDay, String lastSecondBefore,
                                                                    String billingDate) {
        stubCompanyExists();
        stubBillingDay(billingDay);
        existing(PayrollMonthCloseState.EARNINGS_CLOSED, adminId);

        assertThatThrownBy(() -> serviceAt(Instant.parse(lastSecondBefore)).closeFully(companyId, DECEMBER, adminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("December 2026 can't be fully closed before its billing day, " + billingDate + ": until "
                        + "then companies can still approve its attendance, and on billing day the system approves "
                        + "what is left.");

        PayrollMonthCloseView view = serviceAt(Instant.parse(lastSecondBefore).plusSeconds(1))
                .closeFully(companyId, DECEMBER, adminId);
        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
    }

    @Test
    void closeFully_onOrAfterTheBillingDay_ofAMonthWithoutACloseRow_isRefused_andCreatesNoRow() {
        stubCompanyExists();
        stubBillingDay(5);
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, DEC_1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> serviceAt(JAN_5_MIDNIGHT).closeFully(companyId, DECEMBER, adminId))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RELEASED);
        verify(monthCloses, never()).save(any());
        verify(monthCloses, never()).findByIdForUpdate(any());
        verifyNoInteractions(releaser);
    }

    @Test
    void closeFully_ofAnOpenMonth_isRefused_releaseItFirst() {
        stubCompanyExists();
        stubBillingDay(5);
        PayrollMonthClose close = existing(PayrollMonthCloseState.OPEN, null);

        assertThatThrownBy(() -> serviceAt(Instant.parse("2027-01-20T06:30:00Z"))
                .closeFully(companyId, DECEMBER, adminId))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RELEASED);
        assertThat(close.getState()).isEqualTo(PayrollMonthCloseState.OPEN);
        verify(monthCloses, never()).save(any());
        verify(rounder, never()).freeze(any(), any());
        verifyNoInteractions(releaser);
    }

    /**
     * From billing day 00:00 IST a released month closes fully, by the admin: under the month's lock (taken before
     * the row is read and locked), releasing no credit; the month's figures are frozen and its ROUNDING credits posted
     * first (step 2c), in the same transaction.
     */
    @Test
    void closeFully_ofAReleasedMonth_fromItsBillingDay_marksItFullyClosed_byTheAdmin_touchingNoCredit() {
        stubCompanyExists();
        stubBillingDay(5);
        PayrollMonthClose close = existing(PayrollMonthCloseState.EARNINGS_CLOSED, null);
        when(adminActors.findNames(Set.of(adminId))).thenReturn(Map.of(adminId, "Asha Verma"));
        when(rounder.freeze(close, JAN_5_MIDNIGHT)).thenReturn(new MonthEndRounder.Result(2, 1,
                new BigDecimal("0.62"), new BigDecimal("0.617777")));
        PayrollWorkerMonthRepository.RoundingSummary summary = mock(PayrollWorkerMonthRepository.RoundingSummary.class);
        when(summary.getWorkers()).thenReturn(2L);
        when(summary.getRoundOff()).thenReturn(new BigDecimal("0.62"));
        when(summary.getRoundingCredits()).thenReturn(new BigDecimal("0.617777"));
        when(summary.getCreditsPosted()).thenReturn(1L);
        when(workerMonths.summarize(close.getId())).thenReturn(summary);

        PayrollMonthCloseView view = serviceAt(JAN_5_MIDNIGHT).closeFully(companyId, DECEMBER, adminId);

        assertThat(view.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);
        assertThat(view.rounding()).isEqualTo(new PayrollMonthCloseView.Rounding(2, new BigDecimal("0.62"), 1,
                new BigDecimal("0.617777")));
        assertThat(close.getFiguresFrozenAt()).isEqualTo(JAN_5_MIDNIGHT);
        InOrder freezeFirst = inOrder(rounder, monthCloses);
        freezeFirst.verify(rounder).freeze(close, JAN_5_MIDNIGHT);
        freezeFirst.verify(monthCloses).save(close);

        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
        assertThat(view.changed()).isTrue();
        assertThat(view.creditsReleased()).isZero();
        assertThat(view.fullyClosedAt()).isEqualTo(JAN_5_MIDNIGHT);
        assertThat(view.fullyClosedBy()).isEqualTo(new ActorRef(adminId, "Asha Verma", ActorType.ADMIN));
        assertThat(view.earningsClosedAt()).isEqualTo(RELEASED_AT);
        assertThat(view.earningsClosedBy()).as("the nightly release").isEqualTo(ActorRef.SYSTEM);
        assertThat(close.getFullyClosedByAdminId()).isEqualTo(adminId);

        InOrder order = inOrder(companyLookup, monthCloses);
        order.verify(companyLookup).exists(companyId);
        order.verify(monthCloses).lockMonthForClose(companyId, DECEMBER);
        order.verify(monthCloses).findByCompanyIdAndPeriodMonth(companyId, DEC_1);
        order.verify(monthCloses).findByIdForUpdate(close.getId());
        order.verify(monthCloses).save(close);
        verify(payrollCredits, never()).releasePendingOfMonth(any(), any(), any(), anyString());
        verifyNoInteractions(releaser);
    }

    @Test
    void closeFully_withoutABillingDaySetting_letsTheMissingSettingErrorThrough() {
        stubCompanyExists();
        existing(PayrollMonthCloseState.EARNINGS_CLOSED, adminId);
        when(settings.getNumber(eq(PayrollSettingKey.BILLING_DAY), any()))
                .thenThrow(new PayrollRateNotConfiguredException("No value for the payroll setting BILLING_DAY."));

        assertThatThrownBy(() -> serviceAt(JAN_5_MIDNIGHT).closeFully(companyId, DECEMBER, adminId))
                .isInstanceOf(PayrollRateNotConfiguredException.class);
        verify(monthCloses, never()).save(any());
    }

    // ================================================================== closeEarningsForAllCompanies

    @Test
    void releaseAll_ofAMonthThatHasntEnded_isRefused_andLooksNothingUp() {
        assertThatThrownBy(() -> serviceAt(DEC_31_LAST_SECOND).closeEarningsForAllCompanies(DECEMBER, adminId))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_ENDED);
        verifyNoInteractions(monthCloses, payrollCredits, releaser);
    }

    /**
     * Each company in a transaction of its own, a failure reported for its company without stopping the others: a
     * business rule with its own message, anything else as the generic text. A company another release got to first
     * (nothing changed, nothing released) counts nowhere; one whose stray Pending credits were released counts as
     * released.
     */
    @Test
    void releaseAll_releasesEachCompanyInItsOwnTransaction_andReportsEachFailure() {
        UUID first = UUID.randomUUID();
        UUID businessFailure = UUID.randomUUID();
        UUID raced = UUID.randomUUID();
        UUID unexpectedFailure = UUID.randomUUID();
        UUID stray = UUID.randomUUID();
        when(monthCloses.countReleasedInMonth(DEC_1)).thenReturn(4L);
        when(payrollCredits.findCompaniesWithUnreleasedMonth(DEC_1))
                .thenReturn(List.of(first, businessFailure, raced, unexpectedFailure, stray));
        when(releaser.releaseInNewTransaction(first, DECEMBER, adminId)).thenReturn(outcome(true, 12));
        when(releaser.releaseInNewTransaction(businessFailure, DECEMBER, adminId))
                .thenThrow(new BusinessRuleException("Some business rule."));
        when(releaser.releaseInNewTransaction(raced, DECEMBER, adminId)).thenReturn(outcome(false, 0));
        when(releaser.releaseInNewTransaction(unexpectedFailure, DECEMBER, adminId))
                .thenThrow(new IllegalStateException("connection reset"));
        when(releaser.releaseInNewTransaction(stray, DECEMBER, adminId)).thenReturn(outcome(false, 1));

        MonthReleaseAllView view = serviceAt(JAN_1_MIDNIGHT).closeEarningsForAllCompanies(DECEMBER, adminId);

        assertThat(view.yearMonth()).isEqualTo(DECEMBER);
        assertThat(view.companiesReleased()).isEqualTo(2);
        assertThat(view.companiesAlreadyReleased()).as("counted before the loop").isEqualTo(4);
        assertThat(view.creditsReleased()).isEqualTo(13);
        assertThat(view.failures()).containsExactly(
                new BulkActionFailure(businessFailure, "Some business rule."),
                new BulkActionFailure(unexpectedFailure, PayrollMonthCloseService.UNEXPECTED_ERROR));
        assertThat(PayrollMonthCloseService.UNEXPECTED_ERROR).isEqualTo("Unexpected error; see the server log.");

        InOrder order = inOrder(monthCloses, payrollCredits, releaser);
        order.verify(monthCloses).countReleasedInMonth(DEC_1);
        order.verify(payrollCredits).findCompaniesWithUnreleasedMonth(DEC_1);
        order.verify(releaser).releaseInNewTransaction(first, DECEMBER, adminId);
        order.verify(releaser).releaseInNewTransaction(stray, DECEMBER, adminId);
        verify(releaser, never()).release(any(), any(), any());
        verifyNoInteractions(companyLookup);
    }

    @Test
    void releaseAll_withNothingToRelease_answersZeros() {
        when(monthCloses.countReleasedInMonth(DEC_1)).thenReturn(0L);
        when(payrollCredits.findCompaniesWithUnreleasedMonth(DEC_1)).thenReturn(List.of());

        MonthReleaseAllView view = serviceAt(JAN_1_MIDNIGHT).closeEarningsForAllCompanies(DECEMBER, null);

        assertThat(view.companiesReleased()).isZero();
        assertThat(view.companiesAlreadyReleased()).isZero();
        assertThat(view.creditsReleased()).isZero();
        assertThat(view.failures()).isEmpty();
        verifyNoInteractions(releaser);
    }

    @Test
    void releaseAll_byTheSystem_passesNoAdmin() {
        UUID only = UUID.randomUUID();
        when(payrollCredits.findCompaniesWithUnreleasedMonth(DEC_1)).thenReturn(List.of(only));
        when(releaser.releaseInNewTransaction(only, DECEMBER, null)).thenReturn(outcome(true, 0));

        MonthReleaseAllView view = serviceAt(JAN_1_MIDNIGHT).closeEarningsForAllCompanies(DECEMBER, null);

        assertThat(view.companiesReleased()).as("a Daily-only company's month is released too").isEqualTo(1);
        verify(releaser).releaseInNewTransaction(only, DECEMBER, null);
    }

    // ============================================================================================ list

    @Test
    void list_sorted_isRefused_beforeAnyQuery() {
        assertThatThrownBy(() -> serviceAt(JAN_5_MIDNIGHT).list(DECEMBER, null,
                PageRequest.of(0, 20, Sort.by("companyName"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("The month overview has a fixed order (most Pending first) and can't be sorted.");
        verifyNoInteractions(payrollCredits, companyLookup, adminActors);
    }

    /**
     * One aggregate query (unsorted, with the state's name), then one company lookup and one admin lookup for the
     * whole page: a deleted company shows as "Unknown company", the nightly release as the System, a month not
     * released without an actor.
     */
    @Test
    void list_readsOnePage_andLooksUpTheCompaniesAndAdminsOnce() {
        UUID released = UUID.randomUUID();
        UUID bySystem = UUID.randomUUID();
        UUID deleted = UUID.randomUUID();
        Instant at = RELEASED_AT;
        List<MonthOverviewRow> rows = List.of(
                new OverviewRow(deleted, "OPEN", null, null, null, new BigDecimal("900.50"), new BigDecimal("10.00"),
                        3L),
                new OverviewRow(released, "EARNINGS_CLOSED", at, adminId, null, new BigDecimal("0.00"),
                        new BigDecimal("20000.00"), 0L),
                new OverviewRow(bySystem, "FULLY_CLOSED", at, null, JAN_5_MIDNIGHT, null, new BigDecimal("5.1"), null));
        when(payrollCredits.findMonthOverview(eq(DEC_1), eq("EARNINGS_CLOSED"), any(Pageable.class)))
                .thenAnswer(inv -> new PageImpl<>(rows, inv.getArgument(2), 13));
        when(companyLookup.getExisting(anyCollection())).thenReturn(Map.of(
                released, new CompanySummary(released, "C-1", "Acme Foods", UUID.randomUUID()),
                bySystem, new CompanySummary(bySystem, "C-2", "Bharat Steel", UUID.randomUUID())));
        when(adminActors.findNames(Set.of(adminId))).thenReturn(Map.of(adminId, "Asha Verma"));

        PageResponse<PayrollMonthOverviewRowView> page = serviceAt(JAN_5_MIDNIGHT).list(DECEMBER,
                PayrollMonthCloseState.EARNINGS_CLOSED, PageRequest.of(1, 5));

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(payrollCredits).findMonthOverview(eq(DEC_1), eq("EARNINGS_CLOSED"), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(1);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(5);
        assertThat(pageable.getValue().getSort().isSorted()).isFalse();
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(5);
        assertThat(page.totalElements()).isEqualTo(13);
        assertThat(page.content()).extracting(PayrollMonthOverviewRowView::companyId)
                .as("the query's order").containsExactly(deleted, released, bySystem);

        PayrollMonthOverviewRowView unknown = page.content().get(0);
        assertThat(unknown.companyName()).isEqualTo("Unknown company");
        assertThat(unknown.state()).isEqualTo(PayrollMonthCloseState.OPEN);
        assertThat(unknown.earningsClosedBy()).isNull();
        assertThat(unknown.pendingNet()).isEqualByComparingTo("900.50");
        assertThat(unknown.pendingCredits()).isEqualTo(3);

        PayrollMonthOverviewRowView acme = page.content().get(1);
        assertThat(acme.companyName()).isEqualTo("Acme Foods");
        assertThat(acme.state()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(acme.earningsClosedAt()).isEqualTo(at);
        assertThat(acme.earningsClosedBy()).isEqualTo(new ActorRef(adminId, "Asha Verma", ActorType.ADMIN));
        assertThat(acme.releasedNet()).isEqualByComparingTo("20000.00");

        PayrollMonthOverviewRowView bharat = page.content().get(2);
        assertThat(bharat.earningsClosedBy()).isEqualTo(ActorRef.SYSTEM);
        assertThat(bharat.fullyClosedAt()).isEqualTo(JAN_5_MIDNIGHT);
        assertThat(bharat.pendingNet()).as("no Pending").isEqualByComparingTo("0.00");
        assertThat(bharat.pendingNet().scale()).isEqualTo(2);
        assertThat(bharat.releasedNet()).isEqualByComparingTo("5.10");
        assertThat(bharat.releasedNet().scale()).isEqualTo(2);
        assertThat(bharat.pendingCredits()).isZero();

        verify(companyLookup).getExisting(anyCollection());
        verify(adminActors).findNames(Set.of(adminId));
    }

    @Test
    void list_ofAMonthWithoutCredits_looksNothingUp() {
        when(payrollCredits.findMonthOverview(eq(DEC_1), isNull(), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        PageResponse<PayrollMonthOverviewRowView> page = serviceAt(JAN_5_MIDNIGHT).list(DECEMBER, null,
                PageRequest.of(0, 20));

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
        verifyNoInteractions(companyLookup, adminActors);
    }

    // ============================================================================ recordChallanDetails

    @Test
    void recordChallanDetails_allFieldsNull_isRejected() {
        assertThatThrownBy(() -> serviceAt(JAN_5_MIDNIGHT).recordChallanDetails(companyId, DECEMBER, null, null, null))
                .isInstanceOf(ValidationException.class)
                .hasMessage("At least one of trrn/challanNumber/challanFiledAt must be given.");
        verifyNoInteractions(monthCloses);
    }

    @Test
    void recordChallanDetails_noMonthCloseRowYet_is404() {
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, DEC_1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> serviceAt(JAN_5_MIDNIGHT).recordChallanDetails(companyId, DECEMBER, "TRRN1", null,
                null))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("No month-close record yet for this company and month.");
    }

    @Test
    void recordChallanDetails_replacesAllThree_andReturnsTheMonth() {
        existing(PayrollMonthCloseState.FULLY_CLOSED, adminId);
        LocalDate filedAt = LocalDate.of(2027, 1, 12);

        PayrollMonthCloseView view = serviceAt(JAN_5_MIDNIGHT).recordChallanDetails(companyId, DECEMBER, "TRRN123",
                "CHALLAN456", filedAt);

        assertThat(view.trrn()).isEqualTo("TRRN123");
        assertThat(view.challanNumber()).isEqualTo("CHALLAN456");
        assertThat(view.challanFiledAt()).isEqualTo(filedAt);
        assertThat(view.changed()).isFalse();
        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
    }

    // ========================================================================================= helpers

    private MonthReleaseOutcome outcome(boolean changed, int creditsReleased) {
        PayrollMonthClose close = new PayrollMonthClose(companyId, DECEMBER);
        close.closeEarnings(JAN_1_MIDNIGHT, adminId);
        return new MonthReleaseOutcome(close, changed, creditsReleased);
    }

    /** One worker's month totals: only the Pending / Released split and the Pending count matter here. */
    private static WorkerTotals totals(String pendingNet, String releasedNet, Long pendingCredits) {
        BigDecimal pending = new BigDecimal(pendingNet);
        BigDecimal released = new BigDecimal(releasedNet);
        return new WorkerTotals() {
            @Override public UUID getWorkerId() { return UUID.randomUUID(); }
            @Override public Long getCreditDays() { return 1L; }
            @Override public BigDecimal getGross() { return pending.add(released); }
            @Override public BigDecimal getFundTotal() { return BigDecimal.ZERO; }
            @Override public BigDecimal getWorkerStatutory() { return BigDecimal.ZERO; }
            @Override public BigDecimal getCompanyStatutory() { return BigDecimal.ZERO; }
            @Override public BigDecimal getDeductions() { return BigDecimal.ZERO; }
            @Override public BigDecimal getNet() { return pending.add(released); }
            @Override public BigDecimal getPendingNet() { return pending; }
            @Override public BigDecimal getReleasedNet() { return released; }
            @Override public Long getPendingCredits() { return pendingCredits; }
        };
    }

    /** A month overview row as the native query returns it. */
    private record OverviewRow(UUID getCompanyId, String getState, Instant getEarningsClosedAt,
                               UUID getEarningsClosedByAdminId, Instant getFullyClosedAt, BigDecimal getPendingNet,
                               BigDecimal getReleasedNet, Long getPendingCredits) implements MonthOverviewRow {
    }
}
