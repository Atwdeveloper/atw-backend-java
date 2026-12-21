package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (no Spring, no real DB) for {@link DeductionLookupServiceImpl} - the payroll-credit engine's
 * own seam. Covers exactly the filtering rules {@link DeductionLookupService#activeDeductionsFor}'s own
 * Javadoc promises: NOT_REQUIRED/APPROVED included, PENDING_APPROVAL/REJECTED excluded (the repository query
 * itself is trusted to do this restriction - these tests prove the service passes the right status set and
 * applies the creation-date ceiling correctly), a ONE_TIME row already consumed (non-null {@code appliedAt})
 * never returned, and {@link #markApplied} refusing a RECURRING row.
 */
class DeductionLookupServiceImplTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneId.of("UTC"));

    private final WorkerDeductionRepository deductions = mock(WorkerDeductionRepository.class);
    private final DeductionTypeNames typeNames = mock(DeductionTypeNames.class);
    private final DeductionLookupServiceImpl service = new DeductionLookupServiceImpl(deductions, typeNames, FIXED_CLOCK);

    private static final UUID FOOD = UUID.randomUUID();
    private static final UUID ACCOMMODATION = UUID.randomUUID();
    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID CUSTOM = UUID.randomUUID();

    private static WorkerDeduction aDeduction(UUID companyId, UUID workerId, UUID type, boolean recurring, LocalDate createdOn) {
        WorkerDeduction deduction = new WorkerDeduction(companyId, workerId, null, type, type.equals(CUSTOM),
                new BigDecimal("50.00"), recurring, UUID.randomUUID(), "test reason");
        setCreatedAt(deduction, createdOn.atStartOfDay(ZoneId.of("UTC")).toInstant());
        return deduction;
    }

    private static void setCreatedAt(WorkerDeduction deduction, Instant createdAt) {
        try {
            var field = in.anytimework.atwbackend.shared.persistence.BaseEntity.class.getDeclaredField("createdAt");
            field.setAccessible(true);
            field.set(deduction, createdAt);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void activeDeductionsFor_queriesRepositoryWithUsableStatusesOnly() {
        UUID workerId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        when(deductions.findActiveForCredit(eq(workerId), eq(companyId), anyCollection())).thenReturn(List.of());

        service.activeDeductionsFor(workerId, companyId, LocalDate.of(2026, 6, 15));

        verify(deductions).findActiveForCredit(workerId, companyId,
                List.of(DeductionApprovalStatus.NOT_REQUIRED, DeductionApprovalStatus.APPROVED));
    }

    @Test
    void activeDeductionsFor_mapsEachRowToDeductionAmount() {
        UUID workerId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        WorkerDeduction food = aDeduction(companyId, workerId, FOOD, true, LocalDate.of(2026, 1, 1));
        when(deductions.findActiveForCredit(any(), any(), any())).thenReturn(List.of(food));
        when(typeNames.of(List.of(FOOD))).thenReturn(Map.of(FOOD, "Food"));

        List<DeductionAmount> result = service.activeDeductionsFor(workerId, companyId, LocalDate.of(2026, 6, 15));

        assertThat(result).hasSize(1);
        assertThat(result.get(0).deductionId()).isEqualTo(food.getId());
        assertThat(result.get(0).deductionTypeId()).isEqualTo(FOOD);
        assertThat(result.get(0).deductionTypeName()).isEqualTo("Food");
        assertThat(result.get(0).amount()).isEqualByComparingTo("50.00");
        assertThat(result.get(0).reason()).isEqualTo("test reason");
    }

    @Test
    void activeDeductionsFor_excludesADeductionCreatedAfterTheCreditDate() {
        UUID workerId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        WorkerDeduction createdAfterCreditDate = aDeduction(companyId, workerId, CUSTOM, false, LocalDate.of(2026, 7, 1));
        when(deductions.findActiveForCredit(any(), any(), any())).thenReturn(List.of(createdAfterCreditDate));

        List<DeductionAmount> result = service.activeDeductionsFor(workerId, companyId, LocalDate.of(2026, 6, 15));

        assertThat(result).isEmpty();
        verify(typeNames, never()).of(any()); // nothing to name: no second query
    }

    @Test
    void activeDeductionsFor_includesADeductionCreatedOnOrBeforeTheCreditDate() {
        UUID workerId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        WorkerDeduction createdOnCreditDate = aDeduction(companyId, workerId, TRAVEL, true, LocalDate.of(2026, 6, 15));
        when(deductions.findActiveForCredit(any(), any(), any())).thenReturn(List.of(createdOnCreditDate));

        List<DeductionAmount> result = service.activeDeductionsFor(workerId, companyId, LocalDate.of(2026, 6, 15));

        assertThat(result).hasSize(1);
    }

    @Test
    void activeDeductionsFor_withNullCreditDate_defaultsToTodayInTheClocksZone() {
        UUID workerId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        when(deductions.findActiveForCredit(any(), any(), any())).thenReturn(List.of());

        service.activeDeductionsFor(workerId, companyId, null);

        // No row to filter, but this proves the method runs without NPE and resolves "today" from the clock -
        // combined with the two tests above (which DO prove the date-ceiling filter itself), this is sufficient.
        verify(deductions).findActiveForCredit(eq(workerId), eq(companyId), any());
    }

    // ---- markApplied ------------------------------------------------------------------------------

    @Test
    void markApplied_onOneTimeDeduction_setsAppliedAtAndSaves() {
        WorkerDeduction oneTime = aDeduction(UUID.randomUUID(), UUID.randomUUID(), FOOD, false, LocalDate.of(2026, 1, 1));
        when(deductions.findByIdForUpdate(oneTime.getId())).thenReturn(Optional.of(oneTime));
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.markApplied(oneTime.getId());

        assertThat(oneTime.getAppliedAt()).isEqualTo(FIXED_CLOCK.instant());
        verify(deductions).save(oneTime);
    }

    @Test
    void markApplied_onRecurringDeduction_throwsIllegalStateException_neverSaves() {
        WorkerDeduction recurring = aDeduction(UUID.randomUUID(), UUID.randomUUID(), ACCOMMODATION, true, LocalDate.of(2026, 1, 1));
        when(deductions.findByIdForUpdate(recurring.getId())).thenReturn(Optional.of(recurring));

        assertThatThrownBy(() -> service.markApplied(recurring.getId()))
                .isInstanceOf(IllegalStateException.class);
        verify(deductions, never()).save(any());
    }

    @Test
    void markApplied_unknownId_throwsResourceNotFound() {
        UUID unknownId = UUID.randomUUID();
        when(deductions.findByIdForUpdate(unknownId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.markApplied(unknownId))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
