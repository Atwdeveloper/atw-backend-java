package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAssignmentLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAssignmentLookup.DeductionAssignment;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeService;
import in.anytimework.atwbackend.payroll.deduction.application.UsableDeductionType;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.DeductionStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link DeductionService} after the deduction fix (plan §18 AX): a
 * deduction belongs to one vacancy assignment (worker and company come from it), its dates are checked against today
 * and the vacancy, the preview's notes, stop, the maker-checker decision, the derived status, and the list's batching.
 * Today is 29 Dec 2026 in India; the vacancy VAC0000009 runs from 23 Nov 2026 to 22 May 2027.
 */
class DeductionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-29T06:00:00Z");   // 11:30 IST
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);
    private static final LocalDate VACANCY_START = LocalDate.of(2026, 11, 23);
    private static final LocalDate VACANCY_END = LocalDate.of(2027, 5, 22);
    private static final UUID FOOD = UUID.randomUUID();
    private static final UUID ACCOMMODATION = UUID.randomUUID();
    private static final UUID CUSTOM = UUID.randomUUID();

    private final WorkerDeductionRepository deductions = mock(WorkerDeductionRepository.class);
    private final PayrollCreditDeductionRepository lines = mock(PayrollCreditDeductionRepository.class);
    private final DeductionTypeService typeService = mock(DeductionTypeService.class);
    private final DeductionTypeNames typeNames = mock(DeductionTypeNames.class);
    private final DeductionAssignmentLookup assignments = mock(DeductionAssignmentLookup.class);
    private final PayrollCreditIngestionService credits = mock(PayrollCreditIngestionService.class);
    private final Clock clock = Clock.fixed(NOW, ZoneId.of("Asia/Kolkata"));
    // createBulk wraps each item in its own REQUIRES_NEW TransactionTemplate; this stub only needs to hand back a
    // status for TransactionTemplate to run the callback (mirrors ManualAttendanceServiceTest).
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private final UUID companyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID assignmentId = UUID.randomUUID();
    private final UUID requestedByAdminId = UUID.randomUUID();
    private final UUID decidingAdminId = UUID.randomUUID();

    private DeductionService service() {
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(typeService.requireUsable(FOOD)).thenReturn(new UsableDeductionType(FOOD, "Food", false));
        when(typeService.requireUsable(ACCOMMODATION)).thenReturn(new UsableDeductionType(ACCOMMODATION, "Accommodation", false));
        when(typeService.requireUsable(CUSTOM)).thenReturn(new UsableDeductionType(CUSTOM, "Custom", true));
        when(typeNames.of(any())).thenReturn(Map.of(FOOD, "Food", ACCOMMODATION, "Accommodation", CUSTOM, "Custom"));
        when(deductions.save(any())).thenAnswer(inv -> inv.getArgument(0));
        return new DeductionService(deductions, lines, typeService, typeNames, assignments, credits, clock,
                transactionManager);
    }

    private DeductionAssignment assignment(UUID id, boolean active, LocalDate start, LocalDate end) {
        return new DeductionAssignment(id, UUID.randomUUID(), "VAC0000009", companyId, workerId, start, end, active,
                active ? null : NOW.minusSeconds(3600));
    }

    private void assignmentIs(boolean active, LocalDate start, LocalDate end) {
        DeductionAssignment a = assignment(assignmentId, active, start, end);
        when(assignments.find(anyCollection())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return ids.contains(assignmentId) ? Map.of(assignmentId, a) : Map.of();
        });
    }

    private void runningAssignment() {
        assignmentIs(true, VACANCY_START, VACANCY_END);
    }

    private CreateDeductionCommand command(UUID type, String amount, boolean recurring, LocalDate from, LocalDate until) {
        return new CreateDeductionCommand(assignmentId, type, amount == null ? null : new BigDecimal(amount), recurring,
                from, until, requestedByAdminId, "reason");
    }

    private WorkerDeduction saved(UUID type, boolean needsApproval, String amount, boolean recurring, LocalDate from,
                                  LocalDate until) {
        WorkerDeduction d = new WorkerDeduction(companyId, workerId, assignmentId, type, needsApproval,
                new BigDecimal(amount), recurring, from, until, requestedByAdminId, "reason");
        ReflectionTestUtils.setField(d, "id", UUID.randomUUID());
        return d;
    }

    private static List<String> fields(Throwable e) {
        return ((BusinessRuleException) e).getFieldErrors().stream().map(ApiError.FieldError::field).toList();
    }

    private static List<String> messages(Throwable e) {
        return ((BusinessRuleException) e).getFieldErrors().stream().map(ApiError.FieldError::message).toList();
    }

    // =================================================================================================== fields

    @Test
    void create_missingAssignment_isA400() {
        var c = new CreateDeductionCommand(null, FOOD, BigDecimal.TEN, false, null, null, requestedByAdminId, null);

        assertThatThrownBy(() -> service().create(c)).isInstanceOf(ValidationException.class)
                .hasMessageContaining("vacancyApplicationId");
    }

    @Test
    void create_missingType_isA400() {
        assertThatThrownBy(() -> service().create(command(null, "10", false, null, null)))
                .isInstanceOf(ValidationException.class).hasMessageContaining("deductionTypeId");
    }

    @Test
    void create_missingRequester_isA400() {
        var c = new CreateDeductionCommand(assignmentId, FOOD, BigDecimal.TEN, false, null, null, null, null);

        assertThatThrownBy(() -> service().create(c)).isInstanceOf(ValidationException.class)
                .hasMessageContaining("requestedByAdminId");
    }

    @Test
    void create_missingZeroOrNegativeAmount_isA400() {
        for (String amount : new String[]{null, "0", "-5"}) {
            assertThatThrownBy(() -> service().create(command(FOOD, amount, false, null, null))).as(amount)
                    .isInstanceOf(ValidationException.class).hasMessageContaining("amount");
        }
        verify(deductions, never()).save(any());
    }

    @Test
    void create_inactiveOrUnknownType_isRefusedBeforeTheAssignmentIsRead() {
        UUID inactive = UUID.randomUUID();
        DeductionService service = service();
        when(typeService.requireUsable(inactive)).thenThrow(new BusinessRuleException("“Old” is Inactive."));

        assertThatThrownBy(() -> service.create(command(inactive, "10", false, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Inactive");
        verify(assignments, never()).find(anyCollection());
        verify(deductions, never()).save(any());
    }

    // =============================================================================================== assignment

    @Test
    void create_unknownAssignment_isA404() {
        when(assignments.find(anyCollection())).thenReturn(Map.of());

        assertThatThrownBy(() -> service().create(command(FOOD, "10", false, null, null)))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Vacancy assignment not found");
    }

    @Test
    void create_endedAssignment_isRefused_thereIsNoPayLeft() {
        assignmentIs(false, VACANCY_START, VACANCY_END);

        assertThatThrownBy(() -> service().create(command(FOOD, "10", false, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This worker's assignment to VAC0000009 has ended, so there is no pay left to deduct from.");
        verify(deductions, never()).save(any());
    }

    @Test
    void create_takesTheWorkerAndCompanyFromTheAssignment() {
        runningAssignment();
        ArgumentCaptor<WorkerDeduction> saved = ArgumentCaptor.forClass(WorkerDeduction.class);
        DeductionService service = service();

        service.create(command(FOOD, "50.00", true, null, null));

        verify(deductions).save(saved.capture());
        assertThat(saved.getValue().getWorkerId()).isEqualTo(workerId);
        assertThat(saved.getValue().getCompanyId()).isEqualTo(companyId);
        assertThat(saved.getValue().getVacancyApplicationId()).isEqualTo(assignmentId);
        assertThat(saved.getValue().getRequestedByAdminId()).isEqualTo(requestedByAdminId);
    }

    // ==================================================================================================== dates

    @Test
    void create_noStart_startsToday_whenTheVacancyIsRunning() {
        runningAssignment();

        DeductionView view = service().create(command(FOOD, "50.00", false, null, null));

        assertThat(view.deductFrom()).isEqualTo(TODAY);
        assertThat(view.deductUntil()).isNull();
        assertThat(view.status()).isEqualTo(DeductionStatus.ACTIVE);
    }

    @Test
    void create_noStart_startsOnTheVacancysFirstDay_whenItStartsLater() {
        assignmentIs(true, LocalDate.of(2027, 1, 5), VACANCY_END);

        DeductionView view = service().create(command(FOOD, "50.00", false, null, null));

        assertThat(view.deductFrom()).isEqualTo(LocalDate.of(2027, 1, 5));
        assertThat(view.status()).isEqualTo(DeductionStatus.SCHEDULED);
    }

    @Test
    void create_recurringWithDates_keepsThem() {
        runningAssignment();

        DeductionView view = service().create(command(FOOD, "50.00", true, TODAY.plusDays(1), LocalDate.of(2027, 1, 31)));

        assertThat(view.deductFrom()).isEqualTo(TODAY.plusDays(1));
        assertThat(view.deductUntil()).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(view.status()).isEqualTo(DeductionStatus.SCHEDULED);
        assertThat(view.amountRemaining()).isNull();
        assertThat(view.totalDeducted()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("A start yesterday is refused: that day's pay may already be credited")
    void create_startInThePast_isRefused() {
        runningAssignment();

        assertThatThrownBy(() -> service().create(command(FOOD, "50.00", false, TODAY.minusDays(1), null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage("The deduction's dates don't fit.")
                .satisfies(e -> {
                    assertThat(fields(e)).containsExactly("deductFrom");
                    assertThat(messages(e).get(0)).isEqualTo("Pick today (29-Dec-2026) or later: pay for an earlier "
                            + "day may already be credited. To recover money for an earlier day, start today and name "
                            + "that day in the reason.");
                });
        verify(deductions, never()).save(any());
    }

    @Test
    void create_startBeforeTheVacancyStarts_isRefused() {
        assignmentIs(true, LocalDate.of(2027, 1, 5), VACANCY_END);

        assertThatThrownBy(() -> service().create(command(FOOD, "50.00", false, LocalDate.of(2027, 1, 4), null)))
                .satisfies(e -> assertThat(messages(e))
                        .containsExactly("VAC0000009 starts on 05-Jan-2027. Pick that day or later."));
    }

    @Test
    void create_startAfterTheVacancyEnds_isRefused() {
        runningAssignment();

        assertThatThrownBy(() -> service().create(command(FOOD, "50.00", false, VACANCY_END.plusDays(1), null)))
                .satisfies(e -> assertThat(messages(e))
                        .containsExactly("VAC0000009 ends on 22-May-2027. Pick that day or earlier."));
    }

    @Test
    void create_anEndDateOnAOneTimeDeduction_isRefused() {
        runningAssignment();

        assertThatThrownBy(() -> service().create(command(FOOD, "50.00", false, TODAY, TODAY.plusDays(3))))
                .satisfies(e -> {
                    assertThat(fields(e)).containsExactly("deductUntil");
                    assertThat(messages(e).get(0)).startsWith("Only a recurring deduction has an end date.");
                });
    }

    @Test
    void create_anEndBeforeTheStart_isRefused() {
        runningAssignment();

        assertThatThrownBy(() -> service().create(command(FOOD, "50.00", true, TODAY.plusDays(5), TODAY.plusDays(4))))
                .satisfies(e -> assertThat(messages(e))
                        .containsExactly("The end date can't be before the start date (03-Jan-2027)."));
    }

    @Test
    void create_anEndAfterTheVacancyEnds_isRefused() {
        runningAssignment();

        assertThatThrownBy(() -> service().create(command(FOOD, "50.00", true, TODAY, VACANCY_END.plusDays(1))))
                .satisfies(e -> assertThat(messages(e).get(0)).startsWith("VAC0000009 ends on 22-May-2027."));
    }

    @Test
    void create_everyDateProblemIsListed() {
        runningAssignment();

        assertThatThrownBy(() -> service().create(command(FOOD, "50.00", false, TODAY.minusDays(1), TODAY)))
                .satisfies(e -> assertThat(fields(e)).containsExactly("deductFrom", "deductUntil"));
    }

    // ================================================================================================= approval

    @Test
    void create_aTypeWithoutApproval_isUsableAtOnce() {
        runningAssignment();

        DeductionView view = service().create(command(FOOD, "50.00", false, null, null));

        assertThat(view.approvalStatus()).isEqualTo(DeductionApprovalStatus.NOT_REQUIRED);
        assertThat(view.deductionTypeName()).isEqualTo("Food");
        assertThat(view.amountRemaining()).isEqualByComparingTo("50.00");
        assertThat(view.vacancyCode()).isEqualTo("VAC0000009");
    }

    @Test
    void create_aTypeThatNeedsApproval_startsPending() {
        runningAssignment();

        DeductionView view = service().create(command(CUSTOM, "50.00", false, null, null));

        assertThat(view.approvalStatus()).isEqualTo(DeductionApprovalStatus.PENDING_APPROVAL);
        assertThat(view.status()).isEqualTo(DeductionStatus.PENDING_APPROVAL);
    }

    // ===================================================================================================== bulk

    @Test
    void createBulk_partialSuccess_namesTheFailedAssignment() {
        UUID ended = UUID.randomUUID();
        DeductionAssignment running = assignment(assignmentId, true, VACANCY_START, VACANCY_END);
        DeductionAssignment gone = assignment(ended, false, VACANCY_START, VACANCY_END);
        when(assignments.find(anyCollection())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return ids.contains(ended) ? Map.of(ended, gone) : Map.of(assignmentId, running);
        });
        var good = command(FOOD, "30.00", false, null, null);
        var bad = new CreateDeductionCommand(ended, FOOD, new BigDecimal("30.00"), false, null, null,
                requestedByAdminId, null);

        var result = service().createBulk(List.of(good, bad));

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).singleElement().satisfies(f -> {
            assertThat(f.id()).isEqualTo(ended);
            assertThat(f.reason()).contains("has ended");
        });
    }

    @Test
    void createBulk_aDateProblem_isSpelledOutInTheFailure() {
        runningAssignment();

        var result = service().createBulk(List.of(command(FOOD, "30.00", false, TODAY.minusDays(1), null)));

        assertThat(result.failures()).singleElement()
                .satisfies(f -> assertThat(f.reason()).startsWith("The deduction's dates don't fit. Pick today"));
    }

    @Test
    void createBulk_readsTheTypeOncePerRequest() {
        runningAssignment();

        var result = service().createBulk(List.of(command(ACCOMMODATION, "40.00", true, null, null),
                command(ACCOMMODATION, "40.00", true, null, null)));

        assertThat(result.successCount()).isEqualTo(2);
        verify(typeService, times(1)).requireUsable(ACCOMMODATION);
    }

    @Test
    void createBulk_inactiveType_failsTheWholeRequest() {
        UUID inactive = UUID.randomUUID();
        DeductionService service = service();
        when(typeService.requireUsable(inactive)).thenThrow(new BusinessRuleException("“Old” is Inactive."));

        assertThatThrownBy(() -> service.createBulk(List.of(command(inactive, "10", false, null, null))))
                .isInstanceOf(BusinessRuleException.class);
        verify(deductions, never()).save(any());
    }

    @Test
    void createBulk_missingType_isA400ForTheWholeRequest() {
        assertThatThrownBy(() -> service().createBulk(List.of(command(null, "10", false, null, null))))
                .isInstanceOf(ValidationException.class).hasMessageContaining("deductionTypeId");
    }

    // ================================================================================================== preview

    @Test
    void preview_oneTime_explainsCarryForward_andSavesNothing() {
        runningAssignment();

        DeductionPreviewView preview = service().preview(command(FOOD, "800", false, null, null));

        assertThat(preview.deductFrom()).isEqualTo(TODAY);
        assertThat(preview.fromDayAlreadyCredited()).isFalse();
        assertThat(preview.needsApproval()).isFalse();
        assertThat(preview.notes()).containsExactly("₹800.00 comes out of the worker's pay on VAC0000009, starting "
                + "with the first worked day on or after 29-Dec-2026. If the deduction limits let only part of it "
                + "through on a day, the rest comes out of the next worked days.");
        verify(deductions, never()).save(any());
    }

    @Test
    @DisplayName("Today already credited (the worker checked out): a one-time deduction comes out of the next day's pay")
    void preview_todayAlreadyCredited_oneTime() {
        runningAssignment();
        when(credits.hasCreditOn(assignmentId, TODAY)).thenReturn(true);

        DeductionPreviewView preview = service().preview(command(FOOD, "50", false, null, null));

        assertThat(preview.fromDayAlreadyCredited()).isTrue();
        assertThat(preview.notes()).last().isEqualTo("Pay for 29-Dec-2026 is already credited, so this comes out of "
                + "the next worked day's pay.");
    }

    @Test
    void preview_recurring_withAnEndDate_andTodayAlreadyCredited() {
        runningAssignment();
        when(credits.hasCreditOn(assignmentId, TODAY)).thenReturn(true);

        DeductionPreviewView preview = service().preview(command(FOOD, "50", true, null, LocalDate.of(2026, 12, 31)));

        assertThat(preview.notes()).containsExactly(
                "₹50.00 comes out of each worked day's pay on VAC0000009 from 29-Dec-2026 until 31-Dec-2026. Days not "
                        + "worked are not charged, and a day the deduction limits cut short is not made up later.",
                "Pay for 29-Dec-2026 is already credited, so that day isn't charged: charging starts with the next "
                        + "worked day.");
    }

    @Test
    void preview_recurringWithoutAnEnd_runsUntilTheWorkerLeaves_andNamesTheApproval() {
        runningAssignment();

        DeductionPreviewView preview = service().preview(command(CUSTOM, "20", true, null, null));

        assertThat(preview.needsApproval()).isTrue();
        assertThat(preview.notes().get(0)).contains("from 29-Dec-2026 until the worker leaves this vacancy.");
        assertThat(preview.notes()).last().isEqualTo("Custom needs approval by a different admin. Nothing is taken "
                + "until it is approved, and days credited before the approval are not charged.");
    }

    @Test
    void preview_runsTheSameChecksAsCreate() {
        runningAssignment();

        assertThatThrownBy(() -> service().preview(command(FOOD, "50", false, TODAY.minusDays(1), null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage("The deduction's dates don't fit.");
    }

    // ===================================================================================================== stop

    @Test
    void stop_needsAReason() {
        assertThatThrownBy(() -> service().stop(UUID.randomUUID(), decidingAdminId, "  "))
                .isInstanceOf(ValidationException.class).hasMessageContaining("reason");
    }

    @Test
    void stop_unknownId_isA404() {
        UUID unknown = UUID.randomUUID();
        when(deductions.findByIdForUpdate(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().stop(unknown, decidingAdminId, "x"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void stop_anActiveDeduction_stopsItWithWhoWhenAndWhy() {
        runningAssignment();
        WorkerDeduction d = saved(FOOD, false, "50.00", true, TODAY.minusDays(3), null);
        when(deductions.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));

        DeductionView view = service().stop(d.getId(), decidingAdminId, "  No longer eats at the canteen ");

        assertThat(view.status()).isEqualTo(DeductionStatus.STOPPED);
        assertThat(view.stoppedAt()).isEqualTo(NOW);
        assertThat(view.stoppedByAdminId()).isEqualTo(decidingAdminId);
        assertThat(view.stopReason()).isEqualTo("No longer eats at the canteen");
    }

    @Test
    void stop_aPendingDeduction_withdrawsIt() {
        runningAssignment();
        WorkerDeduction d = saved(CUSTOM, true, "50.00", false, TODAY, null);
        when(deductions.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));

        assertThat(service().stop(d.getId(), requestedByAdminId, "Entered by mistake").status())
                .isEqualTo(DeductionStatus.STOPPED);
    }

    @Test
    void stop_isRefused_whenAlreadyStopped_rejected_recovered_orEnded() {
        WorkerDeduction stopped = saved(FOOD, false, "50.00", true, TODAY, null);
        stopped.stop(decidingAdminId, NOW.minusSeconds(86_400), "earlier");
        WorkerDeduction rejected = saved(CUSTOM, true, "50.00", false, TODAY, null);
        rejected.reject(decidingAdminId, NOW);
        WorkerDeduction recovered = saved(FOOD, false, "50.00", false, TODAY.minusDays(5), null);
        ReflectionTestUtils.setField(recovered, "fullyRecoveredAt", NOW.minusSeconds(3600));
        WorkerDeduction ended = saved(FOOD, false, "50.00", true, TODAY.minusDays(9), TODAY.minusDays(1));
        DeductionService service = service();

        Map<WorkerDeduction, String> expected = Map.of(
                stopped, "This deduction was already stopped on 28-Dec-2026.",
                rejected, "A rejected deduction is never taken, so there is nothing to stop.",
                recovered, "This one-time deduction was fully recovered on 29-Dec-2026, so there is nothing left to stop.",
                ended, "This recurring deduction already ended on 28-Dec-2026.");
        expected.forEach((d, message) -> {
            when(deductions.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));
            assertThatThrownBy(() -> service.stop(d.getId(), decidingAdminId, "x"))
                    .isInstanceOf(BusinessRuleException.class).hasMessage(message);
        });
        verify(deductions, never()).save(any());
    }

    // =================================================================================================== decide

    @Test
    void decide_unknownId_isA404() {
        UUID unknown = UUID.randomUUID();
        when(deductions.findByIdForUpdate(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().decide(unknown, true, decidingAdminId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void decide_aStoppedDeduction_isRefused() {
        WorkerDeduction d = saved(CUSTOM, true, "75.00", false, TODAY, null);
        d.stop(requestedByAdminId, NOW, "Withdrawn");
        when(deductions.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));

        assertThatThrownBy(() -> service().decide(d.getId(), true, decidingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This deduction was stopped on 29-Dec-2026, so it can't be approved or rejected.");
    }

    @Test
    void decide_aDeductionMadeWithoutApproval_isRefused() {
        WorkerDeduction d = saved(FOOD, false, "10.00", false, TODAY, null);
        when(deductions.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));

        assertThatThrownBy(() -> service().decide(d.getId(), true, decidingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This deduction needs no approval: its type needed none when it was made.");
    }

    @Test
    void decide_notPending_isRefused() {
        WorkerDeduction d = saved(CUSTOM, true, "75.00", false, TODAY, null);
        d.approve(UUID.randomUUID(), NOW);
        when(deductions.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));

        assertThatThrownBy(() -> service().decide(d.getId(), true, decidingAdminId))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not pending approval");
    }

    @Test
    void decide_byTheRequester_isRefused() {
        WorkerDeduction d = saved(CUSTOM, true, "75.00", false, TODAY, null);
        when(deductions.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));

        assertThatThrownBy(() -> service().decide(d.getId(), true, requestedByAdminId))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("different admin");
    }

    @Test
    void decide_approvedOrRejectedByAnotherAdmin() {
        runningAssignment();
        WorkerDeduction approved = saved(CUSTOM, true, "75.00", false, TODAY, null);
        WorkerDeduction rejected = saved(CUSTOM, true, "75.00", false, TODAY, null);
        when(deductions.findByIdForUpdate(approved.getId())).thenReturn(Optional.of(approved));
        when(deductions.findByIdForUpdate(rejected.getId())).thenReturn(Optional.of(rejected));
        DeductionService service = service();

        DeductionView a = service.decide(approved.getId(), true, decidingAdminId);
        DeductionView r = service.decide(rejected.getId(), false, decidingAdminId);

        assertThat(a.approvalStatus()).isEqualTo(DeductionApprovalStatus.APPROVED);
        assertThat(a.status()).isEqualTo(DeductionStatus.ACTIVE);
        assertThat(a.decidedByAdminId()).isEqualTo(decidingAdminId);
        assertThat(a.decidedAt()).isEqualTo(NOW);
        assertThat(r.status()).isEqualTo(DeductionStatus.REJECTED);
    }

    // =================================================================================================== status

    @Test
    void statusOf_oneTime() {
        DeductionAssignment running = assignment(assignmentId, true, VACANCY_START, VACANCY_END);
        DeductionAssignment left = assignment(assignmentId, false, VACANCY_START, VACANCY_END);
        WorkerDeduction owed = saved(FOOD, false, "800", false, TODAY, null);
        WorkerDeduction later = saved(FOOD, false, "800", false, TODAY.plusDays(1), null);
        WorkerDeduction recovered = saved(FOOD, false, "800", false, TODAY, null);
        ReflectionTestUtils.setField(recovered, "fullyRecoveredAt", NOW);

        assertThat(DeductionService.statusOf(owed, running, TODAY)).isEqualTo(DeductionStatus.ACTIVE);
        assertThat(DeductionService.statusOf(later, running, TODAY)).isEqualTo(DeductionStatus.SCHEDULED);
        assertThat(DeductionService.statusOf(owed, left, TODAY)).isEqualTo(DeductionStatus.NOT_RECOVERED);
        assertThat(DeductionService.statusOf(owed, null, TODAY)).isEqualTo(DeductionStatus.NOT_RECOVERED);
        assertThat(DeductionService.statusOf(recovered, left, TODAY)).isEqualTo(DeductionStatus.RECOVERED);
    }

    @Test
    void statusOf_recurring() {
        DeductionAssignment running = assignment(assignmentId, true, VACANCY_START, VACANCY_END);
        DeductionAssignment left = assignment(assignmentId, false, VACANCY_START, VACANCY_END);
        WorkerDeduction open = saved(FOOD, false, "50", true, TODAY, null);
        WorkerDeduction endsToday = saved(FOOD, false, "50", true, TODAY.minusDays(2), TODAY);
        WorkerDeduction endedYesterday = saved(FOOD, false, "50", true, TODAY.minusDays(2), TODAY.minusDays(1));
        WorkerDeduction later = saved(FOOD, false, "50", true, TODAY.plusDays(2), null);

        assertThat(DeductionService.statusOf(open, running, TODAY)).isEqualTo(DeductionStatus.ACTIVE);
        assertThat(DeductionService.statusOf(endsToday, running, TODAY)).isEqualTo(DeductionStatus.ACTIVE);
        assertThat(DeductionService.statusOf(endedYesterday, running, TODAY)).isEqualTo(DeductionStatus.ENDED);
        assertThat(DeductionService.statusOf(open, left, TODAY)).isEqualTo(DeductionStatus.ENDED);
        assertThat(DeductionService.statusOf(later, running, TODAY)).isEqualTo(DeductionStatus.SCHEDULED);
    }

    @Test
    void statusOf_rejectedStoppedAndPending_comeFirst() {
        DeductionAssignment left = assignment(assignmentId, false, VACANCY_START, VACANCY_END);
        WorkerDeduction pending = saved(CUSTOM, true, "50", false, TODAY, null);
        WorkerDeduction stopped = saved(CUSTOM, true, "50", false, TODAY, null);
        stopped.stop(requestedByAdminId, NOW, "Withdrawn");
        WorkerDeduction rejected = saved(CUSTOM, true, "50", false, TODAY, null);
        rejected.reject(decidingAdminId, NOW);

        assertThat(DeductionService.statusOf(pending, left, TODAY)).isEqualTo(DeductionStatus.PENDING_APPROVAL);
        assertThat(DeductionService.statusOf(stopped, left, TODAY)).isEqualTo(DeductionStatus.STOPPED);
        assertThat(DeductionService.statusOf(rejected, left, TODAY)).isEqualTo(DeductionStatus.REJECTED);
    }

    // ===================================================================================================== list

    @Test
    void list_readsThePagesNamesAssignmentsAndTotalsOnce_andWorksOutWhatIsLeft() {
        runningAssignment();
        WorkerDeduction travel = saved(FOOD, false, "800.00", false, TODAY, null);
        WorkerDeduction canteen = saved(FOOD, false, "50.00", true, TODAY, null);
        Pageable pageable = PageRequest.of(0, 20);
        when(deductions.findAll(org.mockito.ArgumentMatchers.<Specification<WorkerDeduction>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(travel, canteen), pageable, 2));
        when(lines.sumTakenByDeduction(anyCollection())).thenReturn(List.of(
                taken(travel.getId(), "500.000000"), taken(canteen.getId(), "150.000000")));

        PageResponse<DeductionView> page = service().list(
                new DeductionSearchCriteria(null, null, null, null, null, null, null, null), pageable);

        assertThat(page.content()).hasSize(2);
        assertThat(page.content().get(0).totalDeducted()).isEqualByComparingTo("500");
        assertThat(page.content().get(0).amountRemaining()).isEqualByComparingTo("300");
        assertThat(page.content().get(1).totalDeducted()).isEqualByComparingTo("150");
        assertThat(page.content().get(1).amountRemaining()).isNull();
        verify(typeNames, times(1)).of(any());
        verify(assignments, times(1)).find(anyCollection());
        verify(lines, times(1)).sumTakenByDeduction(anyCollection());
    }

    @Test
    void list_byVacancy_asksForTheVacancysAssignments() {
        UUID vacancyId = UUID.randomUUID();
        Pageable pageable = PageRequest.of(0, 20);
        when(assignments.assignmentIdsOfVacancy(vacancyId)).thenReturn(List.of());
        when(deductions.findAll(org.mockito.ArgumentMatchers.<Specification<WorkerDeduction>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        service().list(new DeductionSearchCriteria(null, null, null, vacancyId, null, null, null, null), pageable);

        verify(assignments).assignmentIdsOfVacancy(vacancyId);
    }

    private static PayrollCreditDeductionRepository.DeductionTaken taken(UUID id, String amount) {
        return new PayrollCreditDeductionRepository.DeductionTaken() {
            @Override
            public UUID getDeductionId() {
                return id;
            }

            @Override
            public BigDecimal getTaken() {
                return new BigDecimal(amount);
            }
        };
    }
}
