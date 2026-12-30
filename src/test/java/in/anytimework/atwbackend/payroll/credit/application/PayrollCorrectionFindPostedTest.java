package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrectionCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository.PostedCreditRow;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitReleaseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link PayrollCorrectionServiceImpl#findPosted} (plan §18 AS-58, brief §6.2 item 3): the corrections posted for some
 * attendance approvals, each with its credits, its gross and net change (the sums over its credits) and, per credit,
 * whether it is "to recover" (RELEASED and taking money back, AS-65).
 *
 * <p>The brief asks for at most 3 queries. This repository has no statement counter, so the bound is proven here on the
 * repository calls: the headers, then all their credits, two calls however many approvals and credits there are, and
 * nothing else is touched. The same read against PostgreSQL is in {@code PayrollCorrectionReportsIntegrationTest}.</p>
 */
class PayrollCorrectionFindPostedTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final Instant NOW = Instant.parse("2026-11-20T06:30:00Z");
    private static final Instant FIRST_POSTED_AT = Instant.parse("2026-11-03T05:00:00Z");
    private static final Instant SECOND_POSTED_AT = Instant.parse("2026-11-04T09:15:00Z");
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);
    private static final String REASON = "The check-out was entered late";

    private static final UUID APPLICATION = id("vacancy application");
    private static final UUID MAKER = id("maker");
    private static final UUID CHECKER = id("checker");
    private static final UUID FIRST_APPROVAL = id("first attendance approval");
    private static final UUID SECOND_APPROVAL = id("second attendance approval");
    private static final UUID UNPOSTED_APPROVAL = id("approval with no posted correction");
    private static final UUID FIRST_HEADER = id("first correction header");
    private static final UUID SECOND_HEADER = id("second correction header");
    private static final UUID DAY_CORRECTION = id("correction of the day");
    private static final UUID OVERTIME_CORRECTION = id("correction of the overtime");
    private static final UUID SALARY_CORRECTION = id("correction of the salary day");
    private static final UUID ORIGINAL_DAY = id("original day");
    private static final UUID ORIGINAL_OVERTIME = id("original overtime");
    private static final UUID ORIGINAL_SALARY_DAY = id("original salary day");

    private final PayrollCreditRepository credits = mock(PayrollCreditRepository.class);
    private final PayrollCreditEarningRepository earnings = mock(PayrollCreditEarningRepository.class);
    private final PayrollCreditStatutoryRepository statutoryLines = mock(PayrollCreditStatutoryRepository.class);
    private final PayrollCorrectionRepository corrections = mock(PayrollCorrectionRepository.class);
    private final PayrollExitReleaseRepository exitReleases = mock(PayrollExitReleaseRepository.class);
    private final PayrollAnomalyRepository anomalies = mock(PayrollAnomalyRepository.class);
    private final MonthNetCheck monthNetCheck = mock(MonthNetCheck.class);
    private final CreditReplayLoader replayLoader = mock(CreditReplayLoader.class);
    private final PayrollMonths payrollMonths = mock(PayrollMonths.class);
    private final RunningTotals runningTotals = mock(RunningTotals.class);
    private final CreditDeductions deductions = mock(CreditDeductions.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final PayrollCorrectionServiceImpl service = new PayrollCorrectionServiceImpl(credits, earnings,
            statutoryLines, corrections, exitReleases, anomalies, monthNetCheck, replayLoader, payrollMonths,
            runningTotals, deductions, new JsonMapper(), entityManager, Clock.fixed(NOW, ZoneOffset.UTC),
            mock(StatutoryVersionReader.class), mock(ReleasedPayWatch.class));

    @Test
    void twoPostedCorrections_areReadInTwoRepositoryCalls_withTheirCreditsSumsAndWhatIsToRecover() {
        PayrollCorrection first = header(FIRST_HEADER, FIRST_APPROVAL, false, "Check-out 20:00 → 13:00",
                FIRST_POSTED_AT);
        PayrollCorrection second = header(SECOND_HEADER, SECOND_APPROVAL, true, null, SECOND_POSTED_AT);
        when(corrections.findByAttendanceApprovalIdIn(anyCollection())).thenReturn(List.of(first, second));
        // The query orders its rows by header id, not by the order of the headers: grouping must not depend on it.
        when(corrections.findPostedCredits(List.of(FIRST_HEADER, SECOND_HEADER))).thenReturn(List.of(
                new Row(SALARY_CORRECTION, SECOND_HEADER, ORIGINAL_SALARY_DAY, "SALARY_DAY", NOVEMBER.atDay(1),
                        "RELEASED", "MONTH_RELEASE", "120.500000", "100.250000"),
                new Row(DAY_CORRECTION, FIRST_HEADER, ORIGINAL_DAY, "DAY", OCTOBER.atDay(1), "RELEASED", "AT_ONCE",
                        "-555.555556", "-489.444445"),
                new Row(OVERTIME_CORRECTION, FIRST_HEADER, ORIGINAL_OVERTIME, "OVERTIME", OCTOBER.atDay(1),
                        "PENDING", null, "-250.000000", "-220.000000")));

        // Repeats and nulls are dropped; the approval with no posted correction is simply left out of the answer.
        Map<UUID, PostedCorrection> posted = service.findPosted(Arrays.asList(FIRST_APPROVAL, null, UNPOSTED_APPROVAL,
                FIRST_APPROVAL, SECOND_APPROVAL));

        assertThat(posted.keySet()).containsExactly(FIRST_APPROVAL, SECOND_APPROVAL);

        PostedCorrection firstPosted = posted.get(FIRST_APPROVAL);
        assertThat(firstPosted.payrollCorrectionId()).isEqualTo(FIRST_HEADER);
        assertThat(firstPosted.attendanceApprovalId()).isEqualTo(FIRST_APPROVAL);
        assertThat(firstPosted.postedAt()).isEqualTo(FIRST_POSTED_AT);
        assertThat(firstPosted.selfApproved()).isFalse();
        assertThat(firstPosted.changeSummary()).isEqualTo("Check-out 20:00 → 13:00");
        // RELEASED and taking money back: to recover. PENDING money was never paid out, so nothing to recover yet.
        assertThat(firstPosted.credits()).containsExactly(
                new PostedCorrectionCredit(DAY_CORRECTION, ORIGINAL_DAY, "DAY", OCTOBER, "RELEASED", "AT_ONCE",
                        new BigDecimal("-555.555556"), new BigDecimal("-489.444445"), true),
                new PostedCorrectionCredit(OVERTIME_CORRECTION, ORIGINAL_OVERTIME, "OVERTIME", OCTOBER, "PENDING",
                        null, new BigDecimal("-250.000000"), new BigDecimal("-220.000000"), false));
        assertThat(firstPosted.grossChange()).isEqualTo(new BigDecimal("-805.555556"));
        assertThat(firstPosted.netChange()).isEqualTo(new BigDecimal("-709.444445"));

        PostedCorrection secondPosted = posted.get(SECOND_APPROVAL);
        assertThat(secondPosted.payrollCorrectionId()).isEqualTo(SECOND_HEADER);
        assertThat(secondPosted.postedAt()).isEqualTo(SECOND_POSTED_AT);
        assertThat(secondPosted.selfApproved()).isTrue();
        assertThat(secondPosted.changeSummary()).isNull();
        // A RELEASED correction that pays more is not to recover.
        assertThat(secondPosted.credits()).containsExactly(
                new PostedCorrectionCredit(SALARY_CORRECTION, ORIGINAL_SALARY_DAY, "SALARY_DAY", NOVEMBER,
                        "RELEASED", "MONTH_RELEASE", new BigDecimal("120.500000"), new BigDecimal("100.250000"),
                        false));
        assertThat(secondPosted.grossChange()).isEqualTo(new BigDecimal("120.500000"));
        assertThat(secondPosted.netChange()).isEqualTo(new BigDecimal("100.250000"));

        ArgumentCaptor<Collection<UUID>> asked = collectionCaptor();
        verify(corrections).findByAttendanceApprovalIdIn(asked.capture());
        assertThat(asked.getValue()).containsExactly(FIRST_APPROVAL, UNPOSTED_APPROVAL, SECOND_APPROVAL);
        verify(corrections).findPostedCredits(List.of(FIRST_HEADER, SECOND_HEADER));
        verifyNoMoreInteractions(corrections);
        verifyNoInteractions(credits, earnings, statutoryLines, exitReleases, anomalies, monthNetCheck, replayLoader,
                payrollMonths, runningTotals, deductions, entityManager);
    }

    @Test
    void aHeaderWithNoCreditRows_comesBackWithNoCreditsAndZeroSumsAtTheStoredScale() {
        when(corrections.findByAttendanceApprovalIdIn(anyCollection()))
                .thenReturn(List.of(header(FIRST_HEADER, FIRST_APPROVAL, false, null, FIRST_POSTED_AT)));
        when(corrections.findPostedCredits(List.of(FIRST_HEADER))).thenReturn(List.of());

        PostedCorrection posted = service.findPosted(List.of(FIRST_APPROVAL)).get(FIRST_APPROVAL);

        assertThat(posted.credits()).isEmpty();
        assertThat(posted.grossChange()).isEqualTo(new BigDecimal("0.000000"));
        assertThat(posted.netChange()).isEqualTo(new BigDecimal("0.000000"));
    }

    @Test
    void noIdsOrOnlyNulls_readNothing() {
        assertThat(service.findPosted(List.of())).isEmpty();
        assertThat(service.findPosted(Arrays.asList((UUID) null, null))).isEmpty();

        verifyNoInteractions(corrections);
    }

    @Test
    void approvalsWithNoPostedCorrection_takeOneQuery_andComeBackEmpty() {
        when(corrections.findByAttendanceApprovalIdIn(anyCollection())).thenReturn(List.of());

        assertThat(service.findPosted(List.of(UNPOSTED_APPROVAL))).isEmpty();

        verify(corrections).findByAttendanceApprovalIdIn(anyCollection());
        verify(corrections, never()).findPostedCredits(any());
        verifyNoMoreInteractions(corrections);
    }

    @Test
    void aMissingCollection_isRefusedByName() {
        assertThatNullPointerException().isThrownBy(() -> service.findPosted(null))
                .withMessage("attendanceApprovalIds");
        verifyNoInteractions(corrections);
    }

    // ---- helpers ----

    /** A saved header: the factory's checks run, and the id and creation time are set as saving would. */
    private static PayrollCorrection header(UUID id, UUID approvalId, boolean selfApproved, String changeSummary,
                                            Instant postedAt) {
        PayrollCorrection header = PayrollCorrection.forAttendance(approvalId, APPLICATION, OCTOBER.atDay(5), REASON,
                MAKER, selfApproved ? MAKER : CHECKER, selfApproved, FINGERPRINT, changeSummary);
        ReflectionTestUtils.setField(header, "id", id);
        ReflectionTestUtils.setField(header, "createdAt", postedAt);
        return header;
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Collection<UUID>> collectionCaptor() {
        return ArgumentCaptor.forClass((Class<Collection<UUID>>) (Class<?>) Collection.class);
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("find-posted:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** One CORRECTION credit row as the native query returns it (amounts at the stored scale, 6). */
    private record Row(UUID getCreditId, UUID getPayrollCorrectionId, UUID getCorrectsCreditId,
                       String getCorrectedCreditType, LocalDate getPayrollMonth, String getStatus,
                       String getReleaseKind, BigDecimal getGrossAmount, BigDecimal getNetAmount)
            implements PostedCreditRow {

        Row(UUID creditId, UUID payrollCorrectionId, UUID correctsCreditId, String correctedCreditType,
            LocalDate payrollMonth, String status, String releaseKind, String grossAmount, String netAmount) {
            this(creditId, payrollCorrectionId, correctsCreditId, correctedCreditType, payrollMonth, status,
                    releaseKind, new BigDecimal(grossAmount), new BigDecimal(netAmount));
        }
    }
}
