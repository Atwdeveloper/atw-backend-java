package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryEligibilityDecision;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryEligibilityDecisionRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link StatutoryEligibilityService}: a worker's eligibility for each category with a wage limit (ESIC), decided
 * once per period and kept (plan §18 AI-16). Until the basis wage is confirmed (CA item 3) everyone is eligible and the
 * decision is marked provisional. The decision is inserted if missing and then read back, so the first decision of the
 * period wins even when two credits race. The repository is a Mockito mock returning real decision rows.
 */
class StatutoryEligibilityServiceTest {

    private static final UUID WORKER = id("worker");
    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final LocalDate OCTOBER_1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate MARCH_31 = LocalDate.of(2027, 3, 31);
    private static final UUID EPF = id("category EPF");
    private static final UUID ESIC = id("category ESIC");
    private static final UUID LWF = id("category LWF");

    private final StatutoryEligibilityDecisionRepository repository = mock(StatutoryEligibilityDecisionRepository.class);
    private final StatutoryEligibilityService service = new StatutoryEligibilityService(repository);

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("statutory-eligibility-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static StatutoryLaw.Category epf(boolean enabledHere) {
        return new StatutoryLaw.Category(EPF, "EPF", "EPF", true, enabledHere, true, EligibilityRule.EVERYONE,
                EligibilityPeriod.MONTH, List.of(new StatutoryLaw.Row(id("Employee PF"), "Employee PF", PaidBy.WORKER,
                true, new BigDecimal("12"), new BigDecimal("15000"), null, null)));
    }

    private static StatutoryLaw.Category esic(boolean activeInLaw, boolean enabledHere) {
        if (!activeInLaw) {
            return StatutoryLaw.Category.notInForce(ESIC, "ESIC", "ESIC", enabledHere);
        }
        return new StatutoryLaw.Category(ESIC, "ESIC", "ESIC", true, enabledHere, true, EligibilityRule.WAGE_LIMIT,
                EligibilityPeriod.HALF_YEAR, List.of(new StatutoryLaw.Row(id("Employee ESIC"), "Employee ESIC",
                PaidBy.WORKER, true, new BigDecimal("0.75"), null, null, null)));
    }

    /** A made-up second wage-limit category decided by the month, to show each category is decided on its own. */
    private static StatutoryLaw.Category monthlyWageLimit() {
        return new StatutoryLaw.Category(LWF, "LWF", "Labour Welfare Fund", true, true, false,
                EligibilityRule.WAGE_LIMIT, EligibilityPeriod.MONTH, List.of());
    }

    /** A saved decision row (the entity has no public constructor: the repository inserts it with SQL). */
    private static StatutoryEligibilityDecision decision(UUID categoryId, LocalDate start, LocalDate end,
                                                         boolean eligible, LocalDate decidedOn, BigDecimal basis) {
        StatutoryEligibilityDecision decision = BeanUtils.instantiateClass(StatutoryEligibilityDecision.class);
        ReflectionTestUtils.setField(decision, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(decision, "workerId", WORKER);
        ReflectionTestUtils.setField(decision, "statutoryCategoryId", categoryId);
        ReflectionTestUtils.setField(decision, "periodStart", start);
        ReflectionTestUtils.setField(decision, "periodEnd", end);
        ReflectionTestUtils.setField(decision, "eligible", eligible);
        ReflectionTestUtils.setField(decision, "decidedOn", decidedOn);
        ReflectionTestUtils.setField(decision, "basisAmount", basis);
        return decision;
    }

    private void savedEsic(StatutoryEligibilityDecision row) {
        when(repository.findByWorkerIdAndStatutoryCategoryIdAndPeriodStart(WORKER, ESIC, row.getPeriodStart()))
                .thenReturn(Optional.of(row));
    }

    @Test
    void onlyActiveEnabledWageLimitCategories_areDecided() {
        savedEsic(decision(ESIC, OCTOBER_1, MARCH_31, true, DATE, null));

        StatutoryEligibilityService.Result result = service.decide(WORKER, DATE,
                new StatutoryLaw(List.of(epf(true), esic(true, true))));

        // EPF is for everyone: there is nothing to decide and nothing is saved for it.
        assertThat(result.decisions()).extracting(StatutoryEligibilityService.Decision::categoryId)
                .containsExactly(ESIC);
        verify(repository, never()).insertIfMissing(any(), eq(EPF), any(), any(), anyBoolean(), any());
        verify(repository).insertIfMissing(WORKER, ESIC, OCTOBER_1, MARCH_31, true, DATE);
    }

    @Test
    void aWageLimitCategorySwitchedOffOrNotInForce_isNotDecided() {
        StatutoryEligibilityService.Result off = service.decide(WORKER, DATE,
                new StatutoryLaw(List.of(epf(true), esic(true, false))));
        StatutoryEligibilityService.Result notInForce = service.decide(WORKER, DATE,
                new StatutoryLaw(List.of(esic(false, true))));

        assertThat(off.decisions()).isEmpty();
        assertThat(off.notEligibleCategoryIds()).isEmpty();
        assertThat(notInForce.decisions()).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void theHalfYearPeriods_areAprilToSeptemberAndOctoberToMarch() {
        LocalDate may = LocalDate.of(2026, 5, 20);
        LocalDate february = LocalDate.of(2027, 2, 1);
        when(repository.findByWorkerIdAndStatutoryCategoryIdAndPeriodStart(any(), any(), any()))
                .thenAnswer(invocation -> {
                    LocalDate start = invocation.getArgument(2);
                    LocalDate end = start.getMonthValue() == 4 ? LocalDate.of(start.getYear(), 9, 30)
                            : LocalDate.of(start.getYear() + 1, 3, 31);
                    return Optional.of(decision(ESIC, start, end, true, start, null));
                });
        StatutoryLaw law = new StatutoryLaw(List.of(esic(true, true)));

        service.decide(WORKER, DATE, law);
        service.decide(WORKER, may, law);
        service.decide(WORKER, february, law);

        verify(repository).insertIfMissing(WORKER, ESIC, OCTOBER_1, MARCH_31, true, DATE);
        verify(repository).insertIfMissing(WORKER, ESIC, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 9, 30), true,
                may);
        // February 2027 is still in the half-year that began in October 2026.
        verify(repository).insertIfMissing(WORKER, ESIC, OCTOBER_1, MARCH_31, true, february);
    }

    @Test
    void theDecisionIsInsertedIfMissing_thenReadBack_soTheFirstDecisionOfThePeriodWins() {
        // Decided on 2 October by an earlier credit; today's insert does nothing and the stored row is used.
        LocalDate decidedEarlier = LocalDate.of(2026, 10, 2);
        savedEsic(decision(ESIC, OCTOBER_1, MARCH_31, true, decidedEarlier, null));

        StatutoryEligibilityService.Result result = service.decide(WORKER, DATE,
                new StatutoryLaw(List.of(esic(true, true))));

        InOrder order = inOrder(repository);
        order.verify(repository).insertIfMissing(WORKER, ESIC, OCTOBER_1, MARCH_31, true, DATE);
        order.verify(repository).findByWorkerIdAndStatutoryCategoryIdAndPeriodStart(WORKER, ESIC, OCTOBER_1);
        assertThat(result.decisions()).singleElement().satisfies(d -> {
            assertThat(d.categoryId()).isEqualTo(ESIC);
            assertThat(d.categoryCode()).isEqualTo("ESIC");
            assertThat(d.periodStart()).isEqualTo(OCTOBER_1);
            assertThat(d.periodEnd()).isEqualTo(MARCH_31);
            assertThat(d.eligible()).isTrue();
            assertThat(d.decidedOn()).isEqualTo(decidedEarlier);
        });
        assertThat(result.notEligibleCategoryIds()).isEmpty();
    }

    @Test
    void aStoredNotEligibleDecision_isReturnedInTheSet() {
        savedEsic(decision(ESIC, OCTOBER_1, MARCH_31, false, LocalDate.of(2026, 10, 2), new BigDecimal("25000")));

        StatutoryEligibilityService.Result result = service.decide(WORKER, DATE,
                new StatutoryLaw(List.of(epf(true), esic(true, true))));

        assertThat(result.notEligibleCategoryIds()).containsExactly(ESIC);
        assertThat(result.decisions()).singleElement().satisfies(d -> {
            assertThat(d.eligible()).isFalse();
            assertThat(d.provisional()).isFalse();
        });
    }

    @Test
    void aDecisionWithoutABasisWage_isProvisional() {
        savedEsic(decision(ESIC, OCTOBER_1, MARCH_31, true, DATE, null));

        StatutoryEligibilityService.Result result = service.decide(WORKER, DATE,
                new StatutoryLaw(List.of(esic(true, true))));

        assertThat(result.decisions()).singleElement()
                .satisfies(d -> assertThat(d.provisional()).isTrue());
    }

    @Test
    void eachWageLimitCategory_isDecidedForItsOwnPeriod() {
        savedEsic(decision(ESIC, OCTOBER_1, MARCH_31, true, DATE, null));
        when(repository.findByWorkerIdAndStatutoryCategoryIdAndPeriodStart(WORKER, LWF, LocalDate.of(2026, 11, 1)))
                .thenReturn(Optional.of(decision(LWF, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), false,
                        DATE, new BigDecimal("30000"))));

        StatutoryEligibilityService.Result result = service.decide(WORKER, DATE,
                new StatutoryLaw(List.of(esic(true, true), monthlyWageLimit())));

        verify(repository).insertIfMissing(WORKER, LWF, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), true,
                DATE);
        assertThat(result.decisions()).extracting(StatutoryEligibilityService.Decision::categoryCode)
                .containsExactly("ESIC", "LWF");
        assertThat(result.notEligibleCategoryIds()).containsExactly(LWF);
    }

    @Test
    void aDecisionMissingRightAfterTheInsert_isAnError() {
        when(repository.findByWorkerIdAndStatutoryCategoryIdAndPeriodStart(any(), any(), any()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.decide(WORKER, DATE, new StatutoryLaw(List.of(esic(true, true)))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is missing right after it was saved");
    }

    @Test
    void aLawWithNoCategories_decidesNothing() {
        StatutoryEligibilityService.Result result = service.decide(WORKER, DATE, StatutoryLaw.none());

        assertThat(result.decisions()).isEmpty();
        assertThat(result.notEligibleCategoryIds()).isEmpty();
        verifyNoInteractions(repository);
    }
}
