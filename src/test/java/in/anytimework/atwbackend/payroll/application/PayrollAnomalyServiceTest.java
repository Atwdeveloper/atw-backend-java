package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link PayrollAnomalyService} - Sec 9.5's worklist read/resolve surface. Raising an
 * anomaly is {@code PayrollCreditService}'s own job (covered by {@code PayrollCreditServiceTest}); this
 * class only lists and resolves what already exists.
 */
class PayrollAnomalyServiceTest {

    private final PayrollAnomalyRepository anomalies = mock(PayrollAnomalyRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-02-10T06:00:00Z"), ZoneOffset.UTC);

    private PayrollAnomalyService service() {
        return new PayrollAnomalyService(anomalies, clock);
    }

    private PayrollAnomaly persisted(PayrollAnomaly anomaly) {
        ReflectionTestUtils.setField(anomaly, "id", UUID.randomUUID());
        return anomaly;
    }

    @Test
    void list_pagesThroughTheRepository() {
        // No filters in the criteria -> Specifications.allOf(List.of()) resolves to a null Specification
        // (the "no filter" sentinel JpaSpecificationExecutor itself accepts). nullable(Specification.class)
        // both disambiguates the overload (JpaRepository also inherits findAll(Example, Pageable), so the
        // untyped any() is ambiguous here) AND matches that null argument, unlike any(Specification.class).
        Pageable pageable = PageRequest.of(0, 20);
        when(anomalies.findAll(nullable(org.springframework.data.jpa.domain.Specification.class), eq(pageable)))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of()));

        var result = service().list(new PayrollAnomalySearchCriteria(null, null, null, null), pageable);

        assertThat(result.content()).isEmpty();
    }

    @Test
    void resolve_notFound_throwsResourceNotFound() {
        UUID id = UUID.randomUUID();
        when(anomalies.findByIdForUpdate(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().resolve(id, UUID.randomUUID(), "fixed it"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void resolve_alreadyResolved_throwsBusinessRuleException() {
        PayrollAnomaly anomaly = persisted(new PayrollAnomaly(UUID.randomUUID(), UUID.randomUUID(), null,
                PayrollAnomalyType.MISSING_UAN, Instant.parse("2026-02-01T00:00:00Z"), "no UAN"));
        anomaly.resolve(UUID.randomUUID(), Instant.parse("2026-02-02T00:00:00Z"), "already fixed once");
        when(anomalies.findByIdForUpdate(anomaly.getId())).thenReturn(Optional.of(anomaly));

        assertThatThrownBy(() -> service().resolve(anomaly.getId(), UUID.randomUUID(), "trying again"))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void resolve_happyPath_marksResolved_andReturnsTheView() {
        PayrollAnomaly anomaly = persisted(new PayrollAnomaly(UUID.randomUUID(), UUID.randomUUID(), null,
                PayrollAnomalyType.NEGATIVE_NET, Instant.parse("2026-02-01T00:00:00Z"), "net was negative"));
        when(anomalies.findByIdForUpdate(anomaly.getId())).thenReturn(Optional.of(anomaly));
        when(anomalies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UUID resolvingAdmin = UUID.randomUUID();

        PayrollAnomalyView view = service().resolve(anomaly.getId(), resolvingAdmin, "corrected the deduction");

        assertThat(view.resolved()).isTrue();
        assertThat(view.resolvedByAdminId()).isEqualTo(resolvingAdmin);
        assertThat(view.resolvedAt()).isEqualTo(clock.instant());
        assertThat(view.resolutionNote()).isEqualTo("corrected the deduction");
        assertThat(view.periodMonth()).as("only a MONTH_NET_NEGATIVE names a month").isNull();
    }

    @Test
    void resolve_aMonthNetNegative_isRefused_becauseItResolvesByItself() {
        // Plan §18 AS-62: it resolves once the worker's net for the month is back at zero or more, never by hand.
        PayrollAnomaly anomaly = persisted(PayrollAnomaly.monthNetNegative(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), YearMonth.of(2026, 1), Instant.parse("2026-02-01T00:00:00Z"), "below zero"));
        when(anomalies.findByIdForUpdate(anomaly.getId())).thenReturn(Optional.of(anomaly));

        assertThatThrownBy(() -> service().resolve(anomaly.getId(), UUID.randomUUID(), "looked at it"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This anomaly resolves by itself once the worker's net for the month is back at zero or "
                        + "more, so it can't be resolved by hand.");
        assertThat(anomaly.isResolved()).isFalse();
        verify(anomalies, never()).save(any());
    }

    @Test
    void list_aMonthNetNegative_namesItsMonth() {
        PayrollAnomaly anomaly = persisted(PayrollAnomaly.monthNetNegative(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), YearMonth.of(2026, 1), Instant.parse("2026-02-01T00:00:00Z"), "below zero"));
        Pageable pageable = PageRequest.of(0, 20);
        when(anomalies.findAll(nullable(org.springframework.data.jpa.domain.Specification.class), eq(pageable)))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(anomaly)));

        var result = service().list(new PayrollAnomalySearchCriteria(null, null, null, null), pageable);

        assertThat(result.content()).singleElement().satisfies(view -> {
            assertThat(view.anomalyType()).isEqualTo(PayrollAnomalyType.MONTH_NET_NEGATIVE);
            assertThat(view.periodMonth()).isEqualTo(YearMonth.of(2026, 1));
            assertThat(view.payrollCreditId()).isEqualTo(anomaly.getPayrollCreditId());
        });
    }
}
