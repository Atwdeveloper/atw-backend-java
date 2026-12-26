package in.anytimework.atwbackend.masterdata.application.lookup;

import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.masterdata.domain.SkillCategory;
import in.anytimework.atwbackend.masterdata.domain.SkillCategoryRepository;
import in.anytimework.atwbackend.masterdata.domain.State;
import in.anytimework.atwbackend.masterdata.domain.StateRepository;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the cross-module entry points (no Spring, no real DB): resolve() - specifically that
 * a null asOf defaults to "today" the same way the admin-facing MinimumWageRateService does, rather
 * than silently binding effective_from &lt;= NULL (which SQL three-valued logic makes false for every
 * row, indistinguishable from "nothing configured") - and the three reads payroll's change notices and
 * impact previews use (payroll redesign step 2d): details(), rateIdsOf() and nextActiveFrom().
 */
class MinimumWageRateLookupServiceImplTest {

    private static final Clock IST_CLOCK =
            Clock.fixed(Instant.parse("2026-03-31T20:00:00Z"), ZoneId.of("Asia/Kolkata")); // 2026-04-01 IST

    private final MinimumWageRateRepository rates = mock(MinimumWageRateRepository.class);
    private final StateRepository states = mock(StateRepository.class);
    private final SkillCategoryRepository skillCategories = mock(SkillCategoryRepository.class);
    private final MinimumWageRateLookupServiceImpl service =
            new MinimumWageRateLookupServiceImpl(rates, states, skillCategories, IST_CLOCK);

    private final UUID stateId = UUID.randomUUID();
    private final UUID categoryId = UUID.randomUUID();

    /** A saved-looking row: an id set, as the database would. */
    private static <T extends MinimumWageRate> T withId(T row) {
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    private void namesExist() {
        when(states.findById(stateId)).thenReturn(Optional.of(new State("Rajasthan", "RJ")));
        when(skillCategories.findById(categoryId)).thenReturn(Optional.of(new SkillCategory("Skilled", "SKC0000001")));
    }

    @Test
    void resolve_withNullAsOf_defaultsToTodayInTheClocksZone() {
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());

        Optional<MinimumWageRateSummary> result = service.resolve(stateId, categoryId, null);

        assertThat(result).isEmpty();
        verify(rates).findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(stateId), eq(categoryId), eq(ActiveStatus.ACTIVE), eq(LocalDate.of(2026, 4, 1)));
    }

    @Test
    void resolve_withExplicitAsOf_passesItThroughUnchanged() {
        LocalDate explicitDate = LocalDate.of(2020, 6, 15);
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());

        service.resolve(stateId, categoryId, explicitDate);

        verify(rates).findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(stateId), eq(categoryId), eq(ActiveStatus.ACTIVE), eq(explicitDate));
    }

    // ============================================================================================ details

    /**
     * A future-dated rate changed from the ACTIVE rate in force the day before its date (never itself: it starts on
     * its date), and carries its names, status and reason.
     */
    @Test
    void details_ofAFutureRate_givesTheRateInForceTheDayBeforeAsRateBefore() {
        LocalDate from = LocalDate.of(2026, 7, 1);
        MinimumWageRate rate = withId(MinimumWageRate.scheduled(stateId, categoryId, new BigDecimal("700.00"), from,
                "Notification of 1 Jun 2026"));
        when(rates.findById(rate.getId())).thenReturn(Optional.of(rate));
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                stateId, categoryId, ActiveStatus.ACTIVE, from.minusDays(1)))
                .thenReturn(Optional.of(withId(new MinimumWageRate(stateId, categoryId, new BigDecimal("650.00"),
                        LocalDate.of(2026, 1, 1)))));
        namesExist();

        MinimumWageRateDetails details = service.details(rate.getId()).orElseThrow();

        assertThat(details.id()).isEqualTo(rate.getId());
        assertThat(details.stateId()).isEqualTo(stateId);
        assertThat(details.stateName()).isEqualTo("Rajasthan");
        assertThat(details.skillCategoryId()).isEqualTo(categoryId);
        assertThat(details.skillCategoryName()).isEqualTo("Skilled");
        assertThat(details.minDailyRate()).isEqualByComparingTo("700.00");
        assertThat(details.effectiveFrom()).isEqualTo(from);
        assertThat(details.active()).isTrue();
        assertThat(details.lateNotice()).isFalse();
        assertThat(details.reason()).isEqualTo("Notification of 1 Jun 2026");
        assertThat(details.replacesRateId()).isNull();
        assertThat(details.rateBefore()).isEqualByComparingTo("650.00");
    }

    /** A late notice that replaced a rate changed from the replaced row's rate, whatever was in force before it. */
    @Test
    void details_ofALateNoticeThatReplacedARate_givesTheReplacedRowsRate() {
        LocalDate from = LocalDate.of(2026, 3, 1);
        MinimumWageRate replaced = withId(new MinimumWageRate(stateId, categoryId, new BigDecimal("660.00"), from));
        replaced.deactivate();
        MinimumWageRate notice = withId(MinimumWageRate.lateNotice(stateId, categoryId, new BigDecimal("690.00"), from,
                "Notification of 25 Feb 2026, received late", replaced.getId()));
        when(rates.findById(notice.getId())).thenReturn(Optional.of(notice));
        when(rates.findById(replaced.getId())).thenReturn(Optional.of(replaced));
        namesExist();

        MinimumWageRateDetails details = service.details(notice.getId()).orElseThrow();

        assertThat(details.lateNotice()).isTrue();
        assertThat(details.reason()).isEqualTo("Notification of 25 Feb 2026, received late");
        assertThat(details.replacesRateId()).isEqualTo(replaced.getId());
        assertThat(details.rateBefore()).isEqualByComparingTo("660.00");
        verify(rates, never()).findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any(), any());
    }

    /** The first rate of its pair changed from nothing; a switched-off rate reads as not active. */
    @Test
    void details_ofASwitchedOffFirstRate_hasNoRateBefore_andIsNotActive() {
        MinimumWageRate rate = withId(new MinimumWageRate(stateId, categoryId, new BigDecimal("700.00"),
                LocalDate.of(2026, 7, 1)));
        rate.deactivate();
        when(rates.findById(rate.getId())).thenReturn(Optional.of(rate));
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());
        namesExist();

        MinimumWageRateDetails details = service.details(rate.getId()).orElseThrow();

        assertThat(details.active()).isFalse();
        assertThat(details.rateBefore()).isNull();
        assertThat(details.reason()).isNull();
    }

    @Test
    void details_ofAnUnknownId_isEmpty() {
        UUID unknown = UUID.randomUUID();
        when(rates.findById(unknown)).thenReturn(Optional.empty());

        assertThat(service.details(unknown)).isEmpty();
    }

    // ============================================================================== rateIdsOf / nextActiveFrom

    @Test
    void rateIdsOf_returnsEveryRowOfThePair_asTheRepositoryOrdersThem() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        when(rates.findIdsOfPair(stateId, categoryId)).thenReturn(ids);

        assertThat(service.rateIdsOf(stateId, categoryId)).containsExactlyElementsOf(ids);
    }

    /** The first ACTIVE row strictly after the date; none saved later gives empty. */
    @Test
    void nextActiveFrom_asksForTheFirstActiveRowStrictlyAfterTheDate() {
        LocalDate after = LocalDate.of(2026, 4, 1);
        LocalDate next = LocalDate.of(2026, 10, 1);
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                stateId, categoryId, ActiveStatus.ACTIVE, after))
                .thenReturn(Optional.of(withId(new MinimumWageRate(stateId, categoryId, new BigDecimal("720.00"), next))));

        assertThat(service.nextActiveFrom(stateId, categoryId, after)).contains(next);

        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                stateId, categoryId, ActiveStatus.ACTIVE, next)).thenReturn(Optional.empty());
        assertThat(service.nextActiveFrom(stateId, categoryId, next)).isEmpty();
    }
}
