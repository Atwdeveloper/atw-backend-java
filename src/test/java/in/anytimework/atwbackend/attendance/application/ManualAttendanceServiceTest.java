package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustmentRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link ManualAttendanceService} - mirrors {@code
 * vacancy.application.VacancyApplicationServiceTest}'s style and organization exactly.
 */
class ManualAttendanceServiceTest {

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceAdjustmentRepository adjustments = mock(AttendanceAdjustmentRepository.class);
    private final VacancyAssignmentLookupService vacancyApplicationLookup = mock(VacancyAssignmentLookupService.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC);
    // A plain mock standing in for a real transaction manager - recordManualAttendanceBulk wraps each
    // item in its own REQUIRES_NEW transaction (see that method's own Javadoc); getTransaction() must
    // return a non-null status for TransactionTemplate's own internals to run the callback at all.
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID recordedByAdminId = UUID.randomUUID();
    private final UUID approvingAdminId = UUID.randomUUID();

    private ManualAttendanceService service() {
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return new ManualAttendanceService(attendances, adjustments, vacancyApplicationLookup, workerLookup, adminActorLookup,
                clock, transactionManager);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    private VacancyAssignmentSummary dayShiftSummary() {
        return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, true, Instant.EPOCH,
                VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(), new BigDecimal("100.00"), null, null,
                false, null, null, null, null, null, null, false, false, null, null, null);
    }

    private VacancyAssignmentSummary nightShiftSummary() {
        return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, true, Instant.EPOCH,
                VacancyType.DAILY, LocalTime.of(22, 0), LocalTime.of(6, 0), Set.of(), new BigDecimal("100.00"), null, null,
                false, null, null, null, null, null, null, false, false, null, null, null);
    }

    private VacancyAssignmentSummary pieceRateShiftSummary() {
        return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, true, Instant.EPOCH,
                VacancyType.PIECE_RATE, LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(), new BigDecimal("100.00"), null, null,
                false, null, null, null, null, null, null, false, false, null, null, null);
    }

    private void stubCommonLookups() {
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, new WorkerSummary(workerId, "WRK0000001", "Jane Worker", WorkerStatus.ACTIVE)));
        when(adminActorLookup.findNames(any())).thenReturn(Map.of());
        when(adjustments.findByAttendanceIdOrderByCreatedAtAsc(any())).thenReturn(List.of());
        when(attendances.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // =================================================================================================
    // recordManualAttendance
    // =================================================================================================

    @Test
    void recordManualAttendance_whenCheckInAtNull_throwsValidationException() {
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), null, null, recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("checkInAt");
    }

    @Test
    void recordManualAttendance_whenAttendanceDateInFuture_throwsValidationException() {
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, LocalDate.of(2026, 12, 2),
                clock.instant(), null, recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("future");
    }

    @Test
    void recordManualAttendance_whenCheckOutBeforeCheckIn_throwsValidationException() {
        Instant checkIn = Instant.parse("2026-11-30T10:00:00Z");
        Instant checkOut = Instant.parse("2026-11-30T09:00:00Z");

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), checkIn, checkOut, recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("checkOutAt");
    }

    @Test
    void recordManualAttendance_whenVacancyApplicationNotFound_throwsResourceNotFound() {
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenThrow(new ResourceNotFoundException("Vacancy application not found"));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, LocalDate.of(2026, 11, 30),
                clock.instant(), null, recordedByAdminId))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_noOtherEligibleApprover_selfApproves() {
        stubCommonLookups();
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary());
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(vacancyApplicationId, LocalDate.of(2026, 11, 30)))
                .thenReturn(Optional.empty());
        when(adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, "attendance.approve")).thenReturn(false);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, LocalDate.of(2026, 11, 30),
                Instant.parse("2026-11-30T09:00:00Z"), null, recordedByAdminId);

        assertThat(result.row().approvalStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(result.row().entryMethod()).isEqualTo(EntryMethod.MANUAL);
    }

    @Test
    void recordManualAttendance_otherEligibleApproverExists_pendingApproval() {
        stubCommonLookups();
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary());
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(any(), any())).thenReturn(Optional.empty());
        when(adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, "attendance.approve")).thenReturn(true);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, LocalDate.of(2026, 11, 30),
                Instant.parse("2026-11-30T09:00:00Z"), Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId);

        assertThat(result.row().approvalStatus()).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
        assertThat(result.row().approvalReason()).isEqualTo(ApprovalReason.MANUAL_ENTRY);
    }

    @Test
    void recordManualAttendance_existingRow_reappliesAndOverwritesEntryMethodToManual() {
        stubCommonLookups();
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary());
        Attendance existing = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:05:00Z"), null,
                UUID.randomUUID(), false);
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(vacancyApplicationId, LocalDate.of(2026, 11, 30)))
                .thenReturn(Optional.of(existing));
        when(adminActorLookup.existsOtherAdminWithPermission(any(), any())).thenReturn(true);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, LocalDate.of(2026, 11, 30),
                Instant.parse("2026-11-30T09:00:00Z"), Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId);

        assertThat(result.row().checkInAt()).isEqualTo(Instant.parse("2026-11-30T09:00:00Z"));
        assertThat(result.row().entryMethod()).isEqualTo(EntryMethod.MANUAL);
    }

    @Test
    void recordManualAttendanceBulk_partialSuccess_returnsFailuresForInvalidOnes() {
        stubCommonLookups();
        UUID goodId = UUID.randomUUID();
        UUID badId = UUID.randomUUID();
        when(vacancyApplicationLookup.get(goodId)).thenReturn(new VacancyAssignmentSummary(goodId, vacancyId, workerId, companyId,
                true, Instant.EPOCH, VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(), new BigDecimal("100.00"),
                null, null, false, null, null, null, null, null, null, false, false, null, null, null));
        when(vacancyApplicationLookup.get(badId)).thenThrow(new ResourceNotFoundException("Vacancy application not found"));
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(any(), any())).thenReturn(Optional.empty());
        when(adminActorLookup.existsOtherAdminWithPermission(any(), any())).thenReturn(false);

        var result = service().recordManualAttendanceBulk(List.of(goodId, badId), LocalDate.of(2026, 11, 30),
                Instant.parse("2026-11-30T09:00:00Z"), null, recordedByAdminId);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).hasSize(1);
        assertThat(result.failures().get(0).id()).isEqualTo(badId);
    }

    // =================================================================================================
    // markForgottenCheckout
    // =================================================================================================

    @Test
    void markForgottenCheckout_whenNoCheckIn_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), null, null, recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().markForgottenCheckout(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no check-in");
    }

    @Test
    void markForgottenCheckout_whenRealCheckOutAlready_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:05:00Z"), recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().markForgottenCheckout(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already has a real check-out");
    }

    @Test
    void markForgottenCheckout_happyPath_prefillsScheduledShiftEnd() {
        stubCommonLookups();
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                null, recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary());

        AttendanceDetailView result = service().markForgottenCheckout(UUID.randomUUID());

        assertThat(result.row().checkOutAt()).isEqualTo(Instant.parse("2026-11-30T18:00:00Z"));
        assertThat(result.row().checkOutPrefilled()).isTrue();
        assertThat(result.row().approvalStatus()).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
        assertThat(result.row().approvalReason()).isEqualTo(ApprovalReason.FORGOTTEN_CHECKOUT);
    }

    @Test
    void markForgottenCheckout_nightShift_prefillsNextDayShiftEnd() {
        stubCommonLookups();
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T22:00:00Z"),
                null, recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(nightShiftSummary());

        AttendanceDetailView result = service().markForgottenCheckout(UUID.randomUUID());

        // Shift 22:00 -> 06:00 crosses midnight; the night shift "belongs to the date it starts"
        // (2026-11-30), but its scheduled END instant correctly falls on the NEXT calendar day.
        assertThat(result.row().checkOutAt()).isEqualTo(Instant.parse("2026-12-01T06:00:00Z"));
    }

    // =================================================================================================
    // approveAttendance
    // =================================================================================================

    @Test
    void approveAttendance_whenSelfApproved_throwsBusinessRuleException() {
        Attendance attendance = selfApprovedAttendance();
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().approveAttendance(UUID.randomUUID(), approvingAdminId, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("self-approved");
    }

    @Test
    void approveAttendance_whenNotPending_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        attendance.approve(approvingAdminId, clock.instant());
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().approveAttendance(UUID.randomUUID(), UUID.randomUUID(), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not pending");
    }

    @Test
    void approveAttendance_whenSameAdminAsRecorder_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().approveAttendance(UUID.randomUUID(), recordedByAdminId, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different admin");
    }

    @Test
    void approveAttendance_forgottenCheckout_editedTimeAfterCeiling_throwsBusinessRuleException() {
        Attendance attendance = forgottenCheckoutAttendance();
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary());

        Instant afterCeiling = Instant.parse("2026-11-30T18:30:00Z"); // scheduled end is 18:00

        assertThatThrownBy(() -> service().approveAttendance(UUID.randomUUID(), approvingAdminId, afterCeiling))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("scheduled shift-end");
        verify(adjustments, never()).save(any());
    }

    @Test
    void approveAttendance_forgottenCheckout_editedTimeAtOrBeforeCeiling_succeedsAndLogsAdjustment() {
        stubCommonLookups();
        Attendance attendance = forgottenCheckoutAttendance();
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary());
        Instant editedTime = Instant.parse("2026-11-30T17:45:00Z"); // before the 18:00 scheduled end

        AttendanceDetailView result = service().approveAttendance(UUID.randomUUID(), approvingAdminId, editedTime);

        assertThat(result.row().checkOutAt()).isEqualTo(editedTime);
        assertThat(result.row().approvalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        verify(adjustments).save(any(AttendanceAdjustment.class));
    }

    @Test
    void approveAttendance_manualEntry_editedTimeAnyValue_noCeilingApplies() {
        stubCommonLookups();
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        // toDetailView always resolves the owning assignment to render the view, regardless of whether the
        // (here, skipped - approvalReason is MANUAL_ENTRY, not FORGOTTEN_CHECKOUT) ceiling check runs.
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary());
        Instant farLater = Instant.parse("2026-11-30T23:59:00Z");

        AttendanceDetailView result = service().approveAttendance(UUID.randomUUID(), approvingAdminId, farLater);

        assertThat(result.row().checkOutAt()).isEqualTo(farLater);
    }

    @Test
    void approveAttendance_noEdit_justApproves() {
        stubCommonLookups();
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary());

        AttendanceDetailView result = service().approveAttendance(UUID.randomUUID(), approvingAdminId, null);

        assertThat(result.row().approvalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(result.approvedBy()).isNotNull();
        verify(adjustments, never()).save(any());
    }

    // =================================================================================================
    // recordUnitsCompleted
    // =================================================================================================

    @Test
    void recordUnitsCompleted_nullUnits_throwsValidationException() {
        assertThatThrownBy(() -> service().recordUnitsCompleted(UUID.randomUUID(), null, recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("unitsCompleted");
    }

    @Test
    void recordUnitsCompleted_negativeUnits_throwsValidationException() {
        assertThatThrownBy(() -> service().recordUnitsCompleted(UUID.randomUUID(), new BigDecimal("-1"), recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("unitsCompleted");
    }

    @Test
    void recordUnitsCompleted_attendanceNotFound_throwsResourceNotFoundException() {
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().recordUnitsCompleted(UUID.randomUUID(), new BigDecimal("5"), recordedByAdminId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void recordUnitsCompleted_nonPresentDay_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), AttendanceStatus.ABSENT_UNEXCUSED);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().recordUnitsCompleted(UUID.randomUUID(), new BigDecimal("5"), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("PRESENT day");
    }

    @Test
    void recordUnitsCompleted_nonPieceRateAssignment_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShiftSummary()); // DAILY, not PIECE_RATE.

        assertThatThrownBy(() -> service().recordUnitsCompleted(UUID.randomUUID(), new BigDecimal("5"), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("PIECE_RATE");
    }

    @Test
    void recordUnitsCompleted_noOtherEligibleApprover_selfApproves() {
        stubCommonLookups();
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRateShiftSummary());
        when(adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, "attendance.approve")).thenReturn(false);

        AttendanceDetailView result = service().recordUnitsCompleted(UUID.randomUUID(), new BigDecimal("12"), recordedByAdminId);

        assertThat(result.row().unitsCompleted()).isEqualByComparingTo("12");
        assertThat(result.row().unitsApprovalStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
    }

    @Test
    void recordUnitsCompleted_otherEligibleApproverExists_pendingApproval() {
        stubCommonLookups();
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRateShiftSummary());
        when(adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, "attendance.approve")).thenReturn(true);

        AttendanceDetailView result = service().recordUnitsCompleted(UUID.randomUUID(), new BigDecimal("12"), recordedByAdminId);

        assertThat(result.row().unitsApprovalStatus()).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
    }

    // =================================================================================================
    // approveUnits
    // =================================================================================================

    @Test
    void approveUnits_whenSelfApproved_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        attendance.recordUnitsCompleted(new BigDecimal("12"), recordedByAdminId);
        attendance.markUnitsSelfApproved(recordedByAdminId, clock.instant());
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().approveUnits(UUID.randomUUID(), approvingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("self-approved");
    }

    @Test
    void approveUnits_whenNotPending_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        // unitsApprovalStatus stays null - never recorded at all, so definitely not PENDING_APPROVAL.
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().approveUnits(UUID.randomUUID(), approvingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not pending");
    }

    @Test
    void approveUnits_whenSameAdminAsRecorder_throwsBusinessRuleException() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        attendance.recordUnitsCompleted(new BigDecimal("12"), recordedByAdminId);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));

        assertThatThrownBy(() -> service().approveUnits(UUID.randomUUID(), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different admin");
    }

    @Test
    void approveUnits_happyPath_approves() {
        stubCommonLookups();
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                Instant.parse("2026-11-30T18:00:00Z"), recordedByAdminId, false);
        attendance.recordUnitsCompleted(new BigDecimal("12"), recordedByAdminId);
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.of(attendance));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRateShiftSummary());

        AttendanceDetailView result = service().approveUnits(UUID.randomUUID(), approvingAdminId);

        assertThat(result.row().unitsApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    // ---- fixtures -----------------------------------------------------------------------------------

    private Attendance selfApprovedAttendance() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                null, recordedByAdminId, false);
        attendance.markSelfApproved(recordedByAdminId, clock.instant());
        return attendance;
    }

    private Attendance forgottenCheckoutAttendance() {
        Attendance attendance = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T09:00:00Z"),
                null, recordedByAdminId, false);
        attendance.markForgottenCheckout(Instant.parse("2026-11-30T18:00:00Z"));
        return attendance;
    }
}
