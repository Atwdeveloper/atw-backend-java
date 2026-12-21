package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeService;
import in.anytimework.atwbackend.payroll.deduction.application.UsableDeductionType;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link DeductionService} - every {@link #create}
 * validation branch, the type check (unknown/Inactive types, "needs approval" fixed at creation), the
 * maker-checker "different admin must decide" rule (and pending-only gating) in {@link #decide}, and {@link #createBulk}'s partial-success behavior - mirrors {@code
 * ManualAttendanceServiceTest}'s style for mocking {@link PlatformTransactionManager} to exercise the
 * REQUIRES_NEW-per-item loop without a real Spring context.
 */
class DeductionServiceTest {

    private final WorkerDeductionRepository deductions = mock(WorkerDeductionRepository.class);
    private final DeductionTypeService typeService = mock(DeductionTypeService.class);
    private final DeductionTypeNames typeNames = mock(DeductionTypeNames.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC);
    // A plain mock standing in for a real transaction manager - createBulk wraps each item in its own
    // REQUIRES_NEW TransactionTemplate; this stub just needs to return a non-null status for
    // TransactionTemplate's own internals to run the callback at all (mirrors ManualAttendanceServiceTest).
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private final UUID companyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID requestedByAdminId = UUID.randomUUID();
    private final UUID decidingAdminId = UUID.randomUUID();

    // The V71 seed types (ids are random per database, so random here too).
    private static final UUID FOOD = UUID.randomUUID();
    private static final UUID ACCOMMODATION = UUID.randomUUID();
    private static final UUID CUSTOM = UUID.randomUUID();

    private DeductionService service() {
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(typeService.requireUsable(FOOD)).thenReturn(new UsableDeductionType(FOOD, "Food", false));
        when(typeService.requireUsable(ACCOMMODATION)).thenReturn(new UsableDeductionType(ACCOMMODATION, "Accommodation", false));
        when(typeService.requireUsable(CUSTOM)).thenReturn(new UsableDeductionType(CUSTOM, "Custom", true));
        when(typeNames.of(any())).thenReturn(Map.of(FOOD, "Food", ACCOMMODATION, "Accommodation", CUSTOM, "Custom"));
        return new DeductionService(deductions, typeService, typeNames, companyLookup, workerLookup, clock, transactionManager);
    }

    private CreateDeductionCommand aCommand(UUID type, BigDecimal amount, boolean recurring) {
        return new CreateDeductionCommand(companyId, workerId, null, type, amount, recurring, requestedByAdminId, "reason");
    }

    private void stubCompanyAndWorkerExist() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(workerLookup.exists(workerId)).thenReturn(true);
    }

    // =================================================================================================
    // create - validation
    // =================================================================================================

    @Test
    void create_missingCompanyId_throwsValidationException() {
        var command = new CreateDeductionCommand(null, workerId, null, FOOD, new BigDecimal("10"), false, requestedByAdminId, null);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ValidationException.class).hasMessageContaining("companyId");
    }

    @Test
    void create_missingWorkerId_throwsValidationException() {
        var command = new CreateDeductionCommand(companyId, null, null, FOOD, new BigDecimal("10"), false, requestedByAdminId, null);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ValidationException.class).hasMessageContaining("workerId");
    }

    @Test
    void create_missingDeductionType_throwsValidationException() {
        var command = new CreateDeductionCommand(companyId, workerId, null, null, new BigDecimal("10"), false, requestedByAdminId, null);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ValidationException.class).hasMessageContaining("deductionType");
    }

    @Test
    void create_missingRequestedByAdminId_throwsValidationException() {
        var command = new CreateDeductionCommand(companyId, workerId, null, FOOD, new BigDecimal("10"), false, null, null);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ValidationException.class).hasMessageContaining("requestedByAdminId");
    }

    @Test
    void create_nullAmount_throwsValidationException() {
        var command = aCommand(FOOD, null, false);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ValidationException.class).hasMessageContaining("amount");
    }

    @Test
    void create_zeroAmount_throwsValidationException() {
        var command = aCommand(FOOD, BigDecimal.ZERO, false);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ValidationException.class).hasMessageContaining("amount");
    }

    @Test
    void create_negativeAmount_throwsValidationException() {
        var command = aCommand(FOOD, new BigDecimal("-5"), false);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ValidationException.class).hasMessageContaining("amount");
    }

    @Test
    void create_unknownCompany_throwsResourceNotFound() {
        when(companyLookup.exists(companyId)).thenReturn(false);
        var command = aCommand(FOOD, new BigDecimal("10"), false);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ResourceNotFoundException.class).hasMessageContaining("Company");
        verify(deductions, never()).save(any());
    }

    @Test
    void create_unknownWorker_throwsResourceNotFound() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(workerLookup.exists(workerId)).thenReturn(false);
        var command = aCommand(FOOD, new BigDecimal("10"), false);

        assertThatThrownBy(() -> service().create(command)).isInstanceOf(ResourceNotFoundException.class).hasMessageContaining("Worker");
        verify(deductions, never()).save(any());
    }

    // ---- approvalStatus is set correctly by deduction type -----------------------------------------

    @Test
    void create_foodType_startsNotRequired() {
        stubCompanyAndWorkerExist();
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        DeductionView view = service().create(aCommand(FOOD, new BigDecimal("50.00"), true));

        assertThat(view.approvalStatus()).isEqualTo(DeductionApprovalStatus.NOT_REQUIRED);
        assertThat(view.deductionTypeId()).isEqualTo(FOOD);
        assertThat(view.deductionTypeName()).isEqualTo("Food");
    }

    @Test
    void create_customType_startsPendingApproval() {
        stubCompanyAndWorkerExist();
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        DeductionView view = service().create(aCommand(CUSTOM, new BigDecimal("50.00"), false));

        assertThat(view.approvalStatus()).isEqualTo(DeductionApprovalStatus.PENDING_APPROVAL);
        assertThat(view.deductionTypeName()).isEqualTo("Custom");
    }

    @Test
    void create_inactiveOrUnknownType_isRefusedBeforeAnyLookupOrSave() {
        UUID inactive = UUID.randomUUID();
        DeductionService service = service();
        when(typeService.requireUsable(inactive)).thenThrow(new BusinessRuleException("“Old” is Inactive. Pick an active deduction type."));

        assertThatThrownBy(() -> service.create(aCommand(inactive, new BigDecimal("10"), false)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Inactive");
        verify(companyLookup, never()).exists(any());
        verify(deductions, never()).save(any());
    }

    // =================================================================================================
    // createBulk - partial success
    // =================================================================================================

    @Test
    void createBulk_partialSuccess_returnsFailuresForInvalidOnes() {
        stubCompanyAndWorkerExist();
        UUID badWorkerId = UUID.randomUUID();
        when(workerLookup.exists(badWorkerId)).thenReturn(false);
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));
        var goodCommand = aCommand(FOOD, new BigDecimal("30.00"), false);
        var badCommand = new CreateDeductionCommand(companyId, badWorkerId, null, FOOD, new BigDecimal("30.00"),
                false, requestedByAdminId, null);

        var result = service().createBulk(List.of(goodCommand, badCommand));

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).hasSize(1);
        assertThat(result.failures().get(0).id()).isEqualTo(badWorkerId);
    }

    @Test
    void createBulk_allValid_everyRowSucceeds() {
        stubCompanyAndWorkerExist();
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UUID secondWorkerId = UUID.randomUUID();
        when(workerLookup.exists(secondWorkerId)).thenReturn(true);
        var command1 = aCommand(ACCOMMODATION, new BigDecimal("40.00"), true);
        var command2 = new CreateDeductionCommand(companyId, secondWorkerId, null, ACCOMMODATION,
                new BigDecimal("40.00"), true, requestedByAdminId, null);

        var result = service().createBulk(List.of(command1, command2));

        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.failures()).isEmpty();
        verify(typeService, times(1)).requireUsable(ACCOMMODATION); // once for the request, not once per worker
    }

    @Test
    void createBulk_inactiveType_failsTheWholeRequest() {
        UUID inactive = UUID.randomUUID();
        DeductionService service = service();
        when(typeService.requireUsable(inactive)).thenThrow(new BusinessRuleException("“Old” is Inactive. Pick an active deduction type."));

        assertThatThrownBy(() -> service.createBulk(List.of(aCommand(inactive, new BigDecimal("10"), false))))
                .isInstanceOf(BusinessRuleException.class);
        verify(deductions, never()).save(any());
    }

    @Test
    void createBulk_missingType_isA400ForTheWholeRequest() {
        var command = new CreateDeductionCommand(companyId, workerId, null, null, new BigDecimal("10"), false, requestedByAdminId, null);

        assertThatThrownBy(() -> service().createBulk(List.of(command)))
                .isInstanceOf(ValidationException.class).hasMessageContaining("deductionTypeId");
    }

    // =================================================================================================
    // decide - maker-checker
    // =================================================================================================

    private WorkerDeduction aPendingCustomDeduction() {
        return new WorkerDeduction(companyId, workerId, null, CUSTOM, true, new BigDecimal("75.00"), false, requestedByAdminId, "custom reason");
    }

    @Test
    void decide_unknownId_throwsResourceNotFound() {
        UUID unknownId = UUID.randomUUID();
        when(deductions.findByIdForUpdate(unknownId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().decide(unknownId, true, decidingAdminId)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void decide_deductionMadeWithoutApproval_throwsBusinessRuleException() {
        // Made while its type needed no approval: NOT_REQUIRED for good, even if the type needs approval later.
        WorkerDeduction foodDeduction = new WorkerDeduction(companyId, workerId, null, FOOD, false,
                new BigDecimal("10.00"), false, requestedByAdminId, null);
        when(deductions.findByIdForUpdate(foodDeduction.getId())).thenReturn(Optional.of(foodDeduction));

        assertThatThrownBy(() -> service().decide(foodDeduction.getId(), true, decidingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This deduction needs no approval: its type needed none when it was made.");
    }

    @Test
    void decide_pendingDeductionOfAFoodLikeType_canStillBeApproved() {
        // Approval is fixed at creation: a deduction that started PENDING_APPROVAL is decided on its own status,
        // whatever its type says today.
        WorkerDeduction deduction = new WorkerDeduction(companyId, workerId, null, FOOD, true,
                new BigDecimal("10.00"), false, requestedByAdminId, null);
        when(deductions.findByIdForUpdate(deduction.getId())).thenReturn(Optional.of(deduction));
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service().decide(deduction.getId(), true, decidingAdminId).approvalStatus())
                .isEqualTo(DeductionApprovalStatus.APPROVED);
    }

    @Test
    void decide_notPendingApproval_throwsBusinessRuleException() {
        WorkerDeduction deduction = aPendingCustomDeduction();
        deduction.approve(UUID.randomUUID(), Instant.now());
        when(deductions.findByIdForUpdate(deduction.getId())).thenReturn(Optional.of(deduction));

        assertThatThrownBy(() -> service().decide(deduction.getId(), true, decidingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not pending approval");
    }

    @Test
    void decide_sameAdminWhoRequested_throwsBusinessRuleException() {
        WorkerDeduction deduction = aPendingCustomDeduction();
        when(deductions.findByIdForUpdate(deduction.getId())).thenReturn(Optional.of(deduction));

        assertThatThrownBy(() -> service().decide(deduction.getId(), true, requestedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different admin");
    }

    @Test
    void decide_approvedByDifferentAdmin_setsApprovedStatus() {
        WorkerDeduction deduction = aPendingCustomDeduction();
        when(deductions.findByIdForUpdate(deduction.getId())).thenReturn(Optional.of(deduction));
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        DeductionView view = service().decide(deduction.getId(), true, decidingAdminId);

        assertThat(view.approvalStatus()).isEqualTo(DeductionApprovalStatus.APPROVED);
        assertThat(view.decidedByAdminId()).isEqualTo(decidingAdminId);
        assertThat(view.decidedAt()).isEqualTo(clock.instant());
    }

    @Test
    void decide_rejectedByDifferentAdmin_setsRejectedStatus() {
        WorkerDeduction deduction = aPendingCustomDeduction();
        when(deductions.findByIdForUpdate(deduction.getId())).thenReturn(Optional.of(deduction));
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        DeductionView view = service().decide(deduction.getId(), false, decidingAdminId);

        assertThat(view.approvalStatus()).isEqualTo(DeductionApprovalStatus.REJECTED);
    }
}
