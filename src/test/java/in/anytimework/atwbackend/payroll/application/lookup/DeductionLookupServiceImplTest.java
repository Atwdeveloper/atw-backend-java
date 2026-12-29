package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests (no Spring, no real DB) for {@link DeductionLookupServiceImpl} - the credit writer's seam (the deduction
 * fix, plan §18 AX). The repository query is trusted to do the filtering (its text is checked here for the rules that
 * matter); these tests prove the service passes the assignment, the worker, the date and the usable statuses, that a
 * one-time deduction asks only for what it still owes (its lines on credits that aren't forfeited, summed), that one
 * already covered is marked and skipped, and the two updates.
 */
class DeductionLookupServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-29T06:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneId.of("Asia/Kolkata"));
    private static final LocalDate DATE = LocalDate.of(2026, 12, 29);
    private static final UUID ASSIGNMENT = UUID.randomUUID();
    private static final UUID WORKER = UUID.randomUUID();
    private static final UUID FOOD = UUID.randomUUID();
    private static final UUID TRAVEL = UUID.randomUUID();

    private final WorkerDeductionRepository deductions = mock(WorkerDeductionRepository.class);
    private final PayrollCreditDeductionRepository lines = mock(PayrollCreditDeductionRepository.class);
    private final DeductionTypeNames typeNames = mock(DeductionTypeNames.class);
    private final DeductionLookupServiceImpl service = new DeductionLookupServiceImpl(deductions, lines, typeNames, CLOCK);

    private static WorkerDeduction deduction(UUID type, String amount, boolean recurring) {
        WorkerDeduction d = new WorkerDeduction(UUID.randomUUID(), WORKER, ASSIGNMENT, type, false,
                new BigDecimal(amount), recurring, DATE.minusDays(3), null, UUID.randomUUID(), "test reason");
        ReflectionTestUtils.setField(d, "id", UUID.randomUUID());
        return d;
    }

    private void due(WorkerDeduction... rows) {
        when(deductions.findDueForCredit(ASSIGNMENT, WORKER, DATE, DeductionLookupServiceImpl.USABLE_STATUSES))
                .thenReturn(List.of(rows));
        when(typeNames.of(any())).thenReturn(Map.of(FOOD, "Food", TRAVEL, "Travel"));
    }

    private static PayrollCreditDeductionRepository.DeductionTaken taken(UUID deductionId, String amount) {
        return new PayrollCreditDeductionRepository.DeductionTaken() {
            @Override
            public UUID getDeductionId() {
                return deductionId;
            }

            @Override
            public BigDecimal getTaken() {
                return new BigDecimal(amount);
            }
        };
    }

    // ---- dueFor ---------------------------------------------------------------------------------------------------

    @Test
    void dueFor_asksForTheAssignmentsUsableDeductionsOnTheDate() {
        due();

        assertThat(service.dueFor(ASSIGNMENT, WORKER, DATE)).isEmpty();

        verify(deductions).findDueForCredit(ASSIGNMENT, WORKER, DATE,
                List.of(DeductionApprovalStatus.NOT_REQUIRED, DeductionApprovalStatus.APPROVED));
        verifyNoInteractions(lines, typeNames); // nothing due: no second query
    }

    @Test
    void dueFor_aRecurringDeductionAsksForItsPerDayAmount_andIsNeverSummed() {
        WorkerDeduction canteen = deduction(FOOD, "50.00", true);
        due(canteen);

        List<DeductionAmount> result = service.dueFor(ASSIGNMENT, WORKER, DATE);

        assertThat(result).singleElement().satisfies(d -> {
            assertThat(d.deductionId()).isEqualTo(canteen.getId());
            assertThat(d.amount()).isEqualByComparingTo("50.00");
            assertThat(d.recurring()).isTrue();
            assertThat(d.deductionTypeName()).isEqualTo("Food");
            assertThat(d.reason()).isEqualTo("test reason");
        });
        verifyNoInteractions(lines);
    }

    @Test
    @DisplayName("One-time ₹800 with ₹500 taken before: asks for ₹300")
    void dueFor_aOneTimeDeductionAsksForWhatItStillOwes() {
        WorkerDeduction travel = deduction(TRAVEL, "800.00", false);
        due(travel);
        when(lines.sumTakenByDeduction(List.of(travel.getId()))).thenReturn(List.of(taken(travel.getId(), "500.000000")));

        assertThat(service.dueFor(ASSIGNMENT, WORKER, DATE)).singleElement()
                .satisfies(d -> assertThat(d.amount()).isEqualByComparingTo("300.00"));
    }

    @Test
    void dueFor_aOneTimeDeductionNothingTookYet_asksForItsWholeAmount() {
        WorkerDeduction travel = deduction(TRAVEL, "800.00", false);
        due(travel);
        when(lines.sumTakenByDeduction(List.of(travel.getId()))).thenReturn(List.of());

        assertThat(service.dueFor(ASSIGNMENT, WORKER, DATE)).singleElement()
                .satisfies(d -> assertThat(d.amount()).isEqualByComparingTo("800.00"));
    }

    @Test
    void dueFor_aOneTimeDeductionAlreadyCoveredButNotMarked_isMarkedAndSkipped() {
        WorkerDeduction travel = deduction(TRAVEL, "800.00", false);
        WorkerDeduction canteen = deduction(FOOD, "50.00", true);
        due(travel, canteen);
        when(lines.sumTakenByDeduction(List.of(travel.getId()))).thenReturn(List.of(taken(travel.getId(), "800.00")));

        List<DeductionAmount> result = service.dueFor(ASSIGNMENT, WORKER, DATE);

        assertThat(result).extracting(DeductionAmount::deductionId).containsExactly(canteen.getId());
        verify(deductions).markFullyRecovered(travel.getId(), NOW);
    }

    @Test
    void dueFor_needsAllThreeKeys() {
        assertThatThrownBy(() -> service.dueFor(null, WORKER, DATE)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> service.dueFor(ASSIGNMENT, null, DATE)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> service.dueFor(ASSIGNMENT, WORKER, null)).isInstanceOf(NullPointerException.class);
    }

    // ---- the query's rules ----------------------------------------------------------------------------------------

    @Test
    void theDueQuery_keysOnTheAssignmentAndWorker_andKeepsTheDateStopAndRecoveryRules() throws Exception {
        String jpql = WorkerDeductionRepository.class.getMethod("findDueForCredit", UUID.class, UUID.class,
                LocalDate.class, java.util.Collection.class).getAnnotation(Query.class).value();

        assertThat(jpql)
                .contains("d.vacancyApplicationId = :vacancyApplicationId and d.workerId = :workerId")
                .contains("d.approvalStatus in :approvalStatuses")
                .contains("d.stoppedAt is null")
                .contains("d.deductFrom <= :creditDate")
                .contains("(d.deductUntil is null or d.deductUntil >= :creditDate)")
                .contains("d.recurring = false and d.fullyRecoveredAt is null")
                .doesNotContain("companyId");
    }

    // ---- the updates ----------------------------------------------------------------------------------------------

    @Test
    void markFullyRecovered_stampsTheClocksInstant() {
        service.markFullyRecovered(FOOD);

        verify(deductions).markFullyRecovered(FOOD, NOW);
    }

    @Test
    void reopenAfterForfeit_reopensTheDeductionsOfThoseCredits() {
        List<UUID> credits = List.of(UUID.randomUUID(), UUID.randomUUID());
        when(deductions.reopenRecoveredBy(credits, NOW)).thenReturn(1);

        assertThat(service.reopenAfterForfeit(credits)).isEqualTo(1);
    }

    @Test
    void reopenAfterForfeit_withNoCredits_queriesNothing() {
        assertThat(service.reopenAfterForfeit(List.of())).isZero();

        verify(deductions, never()).reopenRecoveredBy(anyCollection(), eq(NOW));
    }
}
