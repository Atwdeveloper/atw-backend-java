package in.anytimework.atwbackend.masterdata.application;

import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpactPort;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateChangedEvent;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.masterdata.domain.SkillCategory;
import in.anytimework.atwbackend.masterdata.domain.SkillCategoryRepository;
import in.anytimework.atwbackend.masterdata.domain.State;
import in.anytimework.atwbackend.masterdata.domain.StateRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.security.PermissionChecker;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the Clock-dependent behaviour (no Spring, no real DB) - a fixed instant straddling the UTC/IST date
 * boundary is used deliberately, to guard against a regression back to a UTC-only (or system-default-zone) notion of
 * "today" for this India-only business: both the "default to today" lookups and the step 2d date rules (a new rate
 * starts tomorrow or later; only a rate that hasn't started can be switched off) must read the IST date.
 */
class MinimumWageRateServiceTest {

    // 2026-03-31T20:00:00Z is 2026-04-01 01:30 IST (UTC+5:30) - UTC and IST disagree on the date.
    private static final Instant UTC_MARCH_31_IST_APRIL_1 = Instant.parse("2026-03-31T20:00:00Z");
    private static final Clock IST_CLOCK = Clock.fixed(UTC_MARCH_31_IST_APRIL_1, ZoneId.of("Asia/Kolkata"));
    /** Today for {@link #IST_CLOCK} (the UTC date is still 31 March), and tomorrow. */
    private static final LocalDate IST_TODAY = LocalDate.of(2026, 4, 1);
    private static final LocalDate IST_TOMORROW = LocalDate.of(2026, 4, 2);

    private final MinimumWageRateRepository rates = mock(MinimumWageRateRepository.class);
    private final StateRepository states = mock(StateRepository.class);
    private final SkillCategoryRepository skillCategories = mock(SkillCategoryRepository.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final PermissionChecker authz = mock(PermissionChecker.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<MinimumWageImpactPort> impactPort = mock(ObjectProvider.class);

    private final MinimumWageRateService service = new MinimumWageRateService(rates, states, skillCategories,
            entityManager, authz, events, impactPort, IST_CLOCK);

    private final UUID stateId = UUID.randomUUID();
    private final UUID categoryId = UUID.randomUUID();

    private void stateAndCategoryExist() {
        when(states.existsById(stateId)).thenReturn(true);
        when(skillCategories.existsById(categoryId)).thenReturn(true);
    }

    /** A saved-looking rate row (an id set, as the database would). */
    private static MinimumWageRate savedRate(UUID stateId, UUID categoryId, String rate, LocalDate effectiveFrom) {
        MinimumWageRate row = new MinimumWageRate(stateId, categoryId, new BigDecimal(rate), effectiveFrom);
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    @Test
    void resolveEffective_withNullAsOf_usesTheClocksZoneNotUtc() {
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolveEffective(stateId, categoryId, null))
                .isInstanceOf(ResourceNotFoundException.class);

        // The repository must have been asked about 2026-04-01 (the IST calendar date for this
        // instant) - not 2026-03-31, which is what a UTC-zoned clock would have produced.
        verify(rates).findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(stateId), eq(categoryId), eq(ActiveStatus.ACTIVE), eq(IST_TODAY));
    }

    @Test
    void resolveEffective_withExplicitAsOf_ignoresTheClockEntirely() {
        LocalDate explicitDate = LocalDate.of(2020, 1, 1);
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolveEffective(stateId, categoryId, explicitDate))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(rates).findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(stateId), eq(categoryId), eq(ActiveStatus.ACTIVE), eq(explicitDate));
    }

    /** Tomorrow in IST is the earliest date a normal rate may take; the ACTIVE rate already there makes it a 409. */
    @Test
    void create_rejectsADuplicateActiveVersionForTheSameEffectiveDate() {
        stateAndCategoryExist();
        when(rates.findByStateIdAndSkillCategoryIdAndEffectiveFromAndStatus(
                stateId, categoryId, IST_TOMORROW, ActiveStatus.ACTIVE))
                .thenReturn(Optional.of(savedRate(stateId, categoryId, "400.00", IST_TOMORROW)));

        assertThatThrownBy(() -> service.create(
                new CreateMinimumWageRateRequest(stateId, categoryId, new BigDecimal("410.00"), IST_TOMORROW)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("An active rate for this state and skill category already starts on 2 Apr 2026. Switch it "
                        + "off first (only a rate that hasn't started can be switched off), then create the new one.");
        verify(rates, never()).saveAndFlush(any());
        verifyNoInteractions(events);
    }

    /** 1 April is "tomorrow" by the UTC date (31 March) but today in IST: refused, and the message names 2 April. */
    @Test
    void create_forTheIstToday_isRefused_evenThoughItIsTomorrowByTheUtcDate() {
        stateAndCategoryExist();

        assertThatThrownBy(() -> service.create(
                new CreateMinimumWageRateRequest(stateId, categoryId, new BigDecimal("410.00"), IST_TODAY)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A minimum wage starts from tomorrow (2 Apr 2026) or later. A date that has already "
                        + "started is saved only as a late government notice (Super Admin, with a reason).");
        verify(rates, never()).saveAndFlush(any());
    }

    @Test
    void create_aLateNotice_bySomeoneWhoIsntASuperAdmin_isRefusedBeforeAnyRateIsRead() {
        stateAndCategoryExist();
        when(authz.isSuperAdmin()).thenReturn(false);

        assertThatThrownBy(() -> service.create(new CreateMinimumWageRateRequest(stateId, categoryId,
                new BigDecimal("410.00"), IST_TODAY, true, "Notification of 20 Mar 2026")))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(rates, events);
    }

    /** The saved row carries the trimmed reason, and the SAVED event names it. */
    @Test
    void create_aFutureRate_savesItWithTheTrimmedReason_andPublishesSaved() {
        stateAndCategoryExist();
        when(rates.findByStateIdAndSkillCategoryIdAndEffectiveFromAndStatus(any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());
        UUID savedId = UUID.randomUUID();
        when(rates.saveAndFlush(any(MinimumWageRate.class))).thenAnswer(invocation -> {
            MinimumWageRate row = invocation.getArgument(0);
            ReflectionTestUtils.setField(row, "id", savedId);
            return row;
        });

        var created = service.create(new CreateMinimumWageRateRequest(stateId, categoryId, new BigDecimal("410.00"),
                IST_TOMORROW, null, "  Notification of 20 Mar 2026  "));

        assertThat(created.id()).isEqualTo(savedId);
        assertThat(created.lateNotice()).isFalse();
        assertThat(created.reason()).isEqualTo("Notification of 20 Mar 2026");
        assertThat(created.replacesRateId()).isNull();
        verify(events).publishEvent(new MinimumWageRateChangedEvent(savedId, MinimumWageRateChangedEvent.Kind.SAVED));
    }

    /** No impact port bean: the preview still works, without an impact; "none" stands for no rate in force. */
    @Test
    void preview_withoutAnImpactPort_hasNoImpact_andSavesNothing() {
        stateAndCategoryExist();
        when(states.findById(stateId)).thenReturn(Optional.of(new State("Rajasthan", "RJ")));
        when(skillCategories.findById(categoryId)).thenReturn(Optional.of(new SkillCategory("Skilled", "SKC0000001")));
        when(rates.findByStateIdAndSkillCategoryIdAndEffectiveFromAndStatus(any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());
        when(rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                any(), any(), any(), any())).thenReturn(Optional.empty());
        when(impactPort.getIfAvailable()).thenReturn(null);

        MinimumWageRatePreviewView preview = service.preview(
                new CreateMinimumWageRateRequest(stateId, categoryId, new BigDecimal("1234.5"), IST_TOMORROW));

        assertThat(preview.rateBefore()).isNull();
        assertThat(preview.changes()).containsExactly(
                "Minimum wage, Rajasthan · Skilled: none → ₹1,234.50 a day, from 2 Apr 2026.");
        assertThat(preview.warnings()).isEmpty();
        assertThat(preview.impact()).isNull();
        verify(rates, never()).save(any());
        verify(rates, never()).saveAndFlush(any());
        verifyNoInteractions(events);
    }

    /** Today (IST) has started, so its rate stays; tomorrow's rate can still be withdrawn, which publishes WITHDRAWN. */
    @Test
    void updateStatus_switchingOff_readsTheIstDate() {
        MinimumWageRate startedToday = savedRate(stateId, categoryId, "400.00", IST_TODAY);
        MinimumWageRate startsTomorrow = savedRate(stateId, categoryId, "420.00", IST_TOMORROW);
        when(rates.findById(startedToday.getId())).thenReturn(Optional.of(startedToday));
        when(rates.findById(startsTomorrow.getId())).thenReturn(Optional.of(startsTomorrow));
        when(rates.save(any(MinimumWageRate.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> service.updateStatus(startedToday.getId(), ActiveStatus.INACTIVE))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(MinimumWageRateService.STARTED_CANT_BE_SWITCHED_OFF);
        assertThat(startedToday.getStatus()).isEqualTo(ActiveStatus.ACTIVE);

        assertThat(service.updateStatus(startsTomorrow.getId(), ActiveStatus.INACTIVE).status())
                .isEqualTo(ActiveStatus.INACTIVE);
        verify(events).publishEvent(new MinimumWageRateChangedEvent(startsTomorrow.getId(),
                MinimumWageRateChangedEvent.Kind.WITHDRAWN));
    }
}
