package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no database) for {@link AttendanceApprovals}, the shared building blocks of the
 * attendance decisions (payroll redesign step 1h-2, plan §18 AL-2): opening a request (it replaces the current one of
 * the same subject), retiring requests, reading a day's current decisions, and the read rules the payroll sweep, the
 * trial clock and the screens share. The repository and the admin lookup are mocks; the decisions are real entities.
 *
 * <p>"Now" is 10:00 IST on Wednesday 2 December 2026; the requests were asked for at 18:00 IST the day before.</p>
 */
class AttendanceApprovalsTest {

    private static final Instant REQUESTED_AT = Instant.parse("2026-12-01T12:30:00Z");
    private static final Instant NOW = Instant.parse("2026-12-02T04:30:00Z");

    private final AttendanceApprovalRepository repository = mock(AttendanceApprovalRepository.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final AttendanceApprovals approvals = new AttendanceApprovals(repository, adminActorLookup);

    private final UUID attendanceId = UUID.randomUUID();
    /** Entered the day or the units: the maker. */
    private final UUID makerAdminId = UUID.randomUUID();
    private final UUID approverAdminId = UUID.randomUUID();

    // ---- fixtures ---------------------------------------------------------------------------------------------

    /** A pending decision of {@code subject} on the day, the way the attendance services open them. */
    private AttendanceApproval pending(ApprovalSubject subject) {
        return pending(subject, REQUESTED_AT);
    }

    private AttendanceApproval pending(ApprovalSubject subject, Instant requestedAt) {
        return switch (subject) {
            case MANUAL_ENTRY -> AttendanceApproval.manualEntry(attendanceId, makerAdminId,
                    Instant.parse("2026-12-01T03:30:00Z"), Instant.parse("2026-12-01T12:30:00Z"), requestedAt);
            case OVERTIME -> AttendanceApproval.overtime(attendanceId, 90, null, requestedAt);
            case UNITS -> AttendanceApproval.units(attendanceId, new BigDecimal("12.50"), makerAdminId, requestedAt);
            case CORRECTION -> AttendanceApproval.correction(attendanceId, makerAdminId,
                    new CorrectionFacts(null, Instant.parse("2026-12-01T03:30:00Z"),
                            Instant.parse("2026-12-01T13:30:00Z"), null, null, false),
                    CorrectionFacts.prior(AttendanceStatus.PRESENT, Instant.parse("2026-12-01T03:30:00Z"),
                            Instant.parse("2026-12-01T12:30:00Z"), null, 0),
                    "The worker stayed until 19:00.", "ab".repeat(32), new BigDecimal("55.555556"),
                    new BigDecimal("55.555556"), requestedAt);
            default -> AttendanceApproval.request(attendanceId, subject, null, requestedAt);
        };
    }

    /** Approved by the approver: 60 of the 90 overtime minutes, 10 of the 12.50 units. */
    private AttendanceApproval approved(ApprovalSubject subject) {
        AttendanceApproval approval = pending(subject);
        Integer minutes = subject == ApprovalSubject.OVERTIME ? Integer.valueOf(60) : null;
        BigDecimal units = subject == ApprovalSubject.UNITS ? new BigDecimal("10.00") : null;
        approval.approve(approverAdminId, NOW, minutes, units);
        return approval;
    }

    private AttendanceApproval rejected(ApprovalSubject subject) {
        AttendanceApproval approval = pending(subject);
        approval.reject(approverAdminId, NOW, "Not agreed with the company.");
        return approval;
    }

    private static AttendanceApproval withId(AttendanceApproval approval) {
        ReflectionTestUtils.setField(approval, "id", UUID.randomUUID());
        return approval;
    }

    // =================================================================================================================
    // open
    // =================================================================================================================

    @Test
    void open_withNothingCurrentForTheSubject_savesTheRequestPending() {
        AttendanceApproval request = pending(ApprovalSubject.LATE_ARRIVAL);
        when(repository.findByAttendanceIdAndSubjectAndSupersededAtIsNull(attendanceId, ApprovalSubject.LATE_ARRIVAL))
                .thenReturn(Optional.empty());
        when(repository.save(request)).thenReturn(request);

        AttendanceApproval saved = approvals.open(request);

        assertThat(saved).isSameAs(request);
        assertThat(saved.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(saved.getDecidedByAdminId()).isNull();
        verify(repository).save(request);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void open_supersedesTheCurrentRequestOfTheSameSubject_andWritesItBeforeTheNewOne() {
        AttendanceApproval old = pending(ApprovalSubject.OVERTIME, REQUESTED_AT.minus(Duration.ofHours(2)));
        AttendanceApproval request = AttendanceApproval.overtime(attendanceId, 120, null, REQUESTED_AT);
        when(repository.findByAttendanceIdAndSubjectAndSupersededAtIsNull(attendanceId, ApprovalSubject.OVERTIME))
                .thenReturn(Optional.of(old));
        List<ApprovalStatus> oldStatusWhenWritten = new ArrayList<>();
        when(repository.saveAndFlush(old)).thenAnswer(invocation -> {
            oldStatusWhenWritten.add(old.getStatus());
            return old;
        });
        when(repository.save(request)).thenReturn(request);

        approvals.open(request);

        // uq_attendance_approval_current allows one current row per (day, subject), so the old row is written (and
        // flushed) as superseded before the new one is saved.
        InOrder order = inOrder(repository);
        order.verify(repository).saveAndFlush(old);
        order.verify(repository).save(request);
        assertThat(oldStatusWhenWritten).containsExactly(ApprovalStatus.CANCELLED);
        assertThat(old.getSupersededAt()).isEqualTo(REQUESTED_AT);
        assertThat(old.isCurrent()).isFalse();
        assertThat(request.isCurrent()).isTrue();
        assertThat(request.isPending()).isTrue();
    }

    @Test
    void open_keepsAnEarlierDecision_whenANewerRequestReplacesIt() {
        AttendanceApproval old = pending(ApprovalSubject.UNITS);
        old.approve(approverAdminId, REQUESTED_AT.plus(Duration.ofHours(1)), null, new BigDecimal("10.00"));
        Instant enteredAgainAt = REQUESTED_AT.plus(Duration.ofHours(3));
        AttendanceApproval request = AttendanceApproval.units(attendanceId, new BigDecimal("11.00"), makerAdminId,
                enteredAgainAt);
        when(repository.findByAttendanceIdAndSubjectAndSupersededAtIsNull(attendanceId, ApprovalSubject.UNITS))
                .thenReturn(Optional.of(old));
        when(repository.save(request)).thenReturn(request);

        approvals.open(request);

        assertThat(old.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(old.getApprovedUnits()).isEqualByComparingTo("10.00");
        assertThat(old.getDecidedAt()).isEqualTo(REQUESTED_AT.plus(Duration.ofHours(1)));
        assertThat(old.getSupersededAt()).isEqualTo(enteredAgainAt);
        verify(repository).saveAndFlush(old);
        assertThat(request.isPending()).isTrue();
    }

    @Test
    void open_selfApproved_isApprovedInTheMakersName_withAllTheMinutesRecorded() {
        AttendanceApproval request = AttendanceApproval.overtime(attendanceId, 90, makerAdminId, REQUESTED_AT);
        when(repository.findByAttendanceIdAndSubjectAndSupersededAtIsNull(attendanceId, ApprovalSubject.OVERTIME))
                .thenReturn(Optional.empty());
        when(repository.save(request)).thenReturn(request);

        approvals.open(request, true);

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(request.getDecidedByAdminId()).isEqualTo(makerAdminId);
        assertThat(request.getDecidedAt()).isEqualTo(REQUESTED_AT);
        assertThat(request.getApprovedMinutes()).isEqualTo(90);
        verify(repository).save(request);
    }

    @Test
    void open_selfApprovedUnits_approveAllTheUnitsRecorded() {
        AttendanceApproval request = pending(ApprovalSubject.UNITS);
        when(repository.findByAttendanceIdAndSubjectAndSupersededAtIsNull(attendanceId, ApprovalSubject.UNITS))
                .thenReturn(Optional.empty());
        when(repository.save(request)).thenReturn(request);

        approvals.open(request, true);

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(request.getApprovedUnits()).isEqualByComparingTo("12.50");
    }

    // =================================================================================================================
    // supersede
    // =================================================================================================================

    @Test
    void supersede_retiresOnlyTheSubjectsAsked_cancellingPendingOnesAndKeepingDecidedOnes() {
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);
        AttendanceApproval overtime = approved(ApprovalSubject.OVERTIME);
        AttendanceApproval weekOff = pending(ApprovalSubject.WEEK_OFF_WORK);
        when(repository.findByAttendanceIdAndSupersededAtIsNull(attendanceId)).thenReturn(List.of(late, overtime, weekOff));
        Instant at = NOW.plus(Duration.ofHours(1));

        approvals.supersede(attendanceId, List.of(ApprovalSubject.LATE_ARRIVAL, ApprovalSubject.OVERTIME), at);

        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(late.getSupersededAt()).isEqualTo(at);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(60);
        assertThat(overtime.getSupersededAt()).isEqualTo(at);
        assertThat(weekOff.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(weekOff.isCurrent()).isTrue();
        verify(repository).flush();
    }

    @Test
    void supersede_withNothingToRetire_writesNothing() {
        AttendanceApproval weekOff = pending(ApprovalSubject.WEEK_OFF_WORK);
        when(repository.findByAttendanceIdAndSupersededAtIsNull(attendanceId)).thenReturn(List.of(weekOff));

        approvals.supersede(attendanceId, List.of(ApprovalSubject.OVERTIME), NOW);

        assertThat(weekOff.isCurrent()).isTrue();
        assertThat(weekOff.isPending()).isTrue();
        verify(repository, never()).flush();
    }

    // =================================================================================================================
    // reading a day's decisions
    // =================================================================================================================

    @Test
    void currentAndHistory_readTheDaysDecisions() {
        AttendanceApproval old = pending(ApprovalSubject.UNITS);
        old.supersede(NOW);
        AttendanceApproval units = pending(ApprovalSubject.UNITS);
        when(repository.findByAttendanceIdAndSupersededAtIsNull(attendanceId)).thenReturn(List.of(units));
        when(repository.findByAttendanceIdOrderByCreatedAtAsc(attendanceId)).thenReturn(List.of(old, units));

        assertThat(approvals.current(attendanceId)).containsExactly(units);
        assertThat(approvals.history(attendanceId)).containsExactly(old, units);
    }

    @Test
    void currentByDay_withNoDays_makesNoQuery() {
        assertThat(approvals.currentByDay(List.of())).isEmpty();

        verifyNoInteractions(repository);
    }

    @Test
    void currentByDay_groupsTheCurrentDecisionsByDay_inOneQuery() {
        UUID otherDay = UUID.randomUUID();
        UUID dayWithNone = UUID.randomUUID();
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);
        AttendanceApproval units = AttendanceApproval.units(otherDay, new BigDecimal("4"), makerAdminId, REQUESTED_AT);
        List<UUID> days = List.of(attendanceId, otherDay, dayWithNone);
        when(repository.findByAttendanceIdInAndSupersededAtIsNull(days)).thenReturn(List.of(late, units, overtime));

        Map<UUID, List<AttendanceApproval>> byDay = approvals.currentByDay(days);

        assertThat(byDay).containsOnlyKeys(attendanceId, otherDay);
        assertThat(byDay.get(attendanceId)).containsExactly(late, overtime);
        assertThat(byDay.get(otherDay)).containsExactly(units);
        verify(repository).findByAttendanceIdInAndSupersededAtIsNull(days);
    }

    @Test
    void otherApproverExists_asksForAnotherAdminHoldingTheApprovePermission() {
        when(adminActorLookup.existsOtherAdminWithPermission(makerAdminId, "attendance.approve")).thenReturn(true);
        when(adminActorLookup.existsOtherAdminWithPermission(approverAdminId, "attendance.approve")).thenReturn(false);

        assertThat(approvals.otherApproverExists(makerAdminId)).isTrue();
        assertThat(approvals.otherApproverExists(approverAdminId)).isFalse();
    }

    // =================================================================================================================
    // the read rules
    // =================================================================================================================

    @Test
    void currentOf_findsTheCurrentDecisionOfThatSubject_andSkipsReplacedOnes() {
        AttendanceApproval oldUnits = approved(ApprovalSubject.UNITS);
        oldUnits.supersede(NOW);
        AttendanceApproval units = pending(ApprovalSubject.UNITS);
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);

        assertThat(AttendanceApprovals.currentOf(List.of(oldUnits, units, late), ApprovalSubject.UNITS)).containsSame(units);
        assertThat(AttendanceApprovals.currentOf(List.of(oldUnits, late), ApprovalSubject.UNITS)).isEmpty();
        assertThat(AttendanceApprovals.currentOf(List.of(), ApprovalSubject.OVERTIME)).isEmpty();
    }

    @Test
    void anyPending_whileAnyCurrentDecisionWaits() {
        assertThat(AttendanceApprovals.anyPending(List.of())).isFalse();
        assertThat(AttendanceApprovals.anyPending(List.of(approved(ApprovalSubject.LATE_ARRIVAL),
                rejected(ApprovalSubject.OVERTIME)))).isFalse();
        assertThat(AttendanceApprovals.anyPending(List.of(approved(ApprovalSubject.LATE_ARRIVAL),
                pending(ApprovalSubject.OVERTIME)))).isTrue();
    }

    @Test
    void anyPending_andDayHeld_ignoreAPendingCorrection() {
        // Payroll redesign step 2a-2 (AS-57): the day it corrects is paid the same with or without it.
        assertThat(AttendanceApprovals.anyPending(List.of(pending(ApprovalSubject.CORRECTION)))).isFalse();
        assertThat(AttendanceApprovals.dayHeld(List.of(pending(ApprovalSubject.CORRECTION)))).isFalse();
        assertThat(AttendanceApprovals.anyPending(List.of(pending(ApprovalSubject.CORRECTION),
                pending(ApprovalSubject.WEEK_OFF_WORK)))).isTrue();
    }

    @Test
    void pendingOtherThanCorrection_areTheCurrentDecisionsStillWaiting_oldestFirst_withoutTheCorrection() {
        // AS-49: a correction waits for these to be decided first.
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME, REQUESTED_AT.plus(Duration.ofHours(1)));
        AttendanceApproval units = pending(ApprovalSubject.UNITS, REQUESTED_AT);
        AttendanceApproval correction = pending(ApprovalSubject.CORRECTION);
        AttendanceApproval decided = approved(ApprovalSubject.LATE_ARRIVAL);
        AttendanceApproval replaced = pending(ApprovalSubject.NORMAL_DAY);
        replaced.supersede(NOW);
        List<AttendanceApproval> current = List.of(overtime, correction, decided, units, replaced);

        assertThat(AttendanceApprovals.pendingOtherThanCorrection(current)).containsExactly(units, overtime);
        assertThat(AttendanceApprovals.pendingOtherThanCorrection(List.of(correction, decided))).isEmpty();

        when(repository.findByAttendanceIdAndSupersededAtIsNull(attendanceId)).thenReturn(List.of(correction, units));
        assertThat(approvals.pendingOtherThanCorrection(attendanceId)).containsExactly(units);
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"MANUAL_ENTRY", "FORGOTTEN_CHECKOUT", "LATE_ARRIVAL", "NORMAL_DAY"})
    void dayHeld_byAPendingDecisionAboutTheDayItself_untilItIsDecided(ApprovalSubject subject) {
        assertThat(AttendanceApprovals.dayHeld(List.of(pending(subject)))).isTrue();
        assertThat(AttendanceApprovals.dayHeld(List.of(approved(subject)))).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"OVERTIME", "WEEK_OFF_WORK", "UNITS"})
    void dayHeld_neverByAPendingOvertimeWeekOffOrUnitsDecision(ApprovalSubject subject) {
        // These gate only their own pay (plan §18 AJ-10, AL-3); the trial clock and the day credit don't wait for them.
        assertThat(AttendanceApprovals.dayHeld(List.of(pending(subject)))).isFalse();
        assertThat(AttendanceApprovals.anyPending(List.of(pending(subject)))).isTrue();
    }

    @Test
    void dayHeld_notByARejectedLateArrivalOrNormalDay() {
        // A rejected late arrival or normal day is still paid for the time worked, only flagged (AJ-14, AN-3).
        assertThat(AttendanceApprovals.dayHeld(List.of(rejected(ApprovalSubject.LATE_ARRIVAL)))).isFalse();
        assertThat(AttendanceApprovals.dayHeld(List.of(rejected(ApprovalSubject.NORMAL_DAY)))).isFalse();
    }

    @Test
    void unitsDecided_onceTheUnitsAreApprovedOrRejected() {
        AttendanceApproval selfApproved = pending(ApprovalSubject.UNITS);
        selfApproved.selfApprove(REQUESTED_AT);

        assertThat(AttendanceApprovals.unitsDecided(List.of())).isFalse();
        assertThat(AttendanceApprovals.unitsDecided(List.of(pending(ApprovalSubject.UNITS)))).isFalse();
        assertThat(AttendanceApprovals.unitsDecided(List.of(approved(ApprovalSubject.UNITS)))).isTrue();
        assertThat(AttendanceApprovals.unitsDecided(List.of(selfApproved))).isTrue();
        assertThat(AttendanceApprovals.unitsDecided(List.of(rejected(ApprovalSubject.UNITS)))).isTrue();
        assertThat(AttendanceApprovals.unitsDecided(List.of(approved(ApprovalSubject.LATE_ARRIVAL)))).isFalse();
    }

    @Test
    void paidUnits_areTheUnitsApproved_orNoneWhenRejected() {
        AttendanceApproval selfApproved = pending(ApprovalSubject.UNITS);
        selfApproved.selfApprove(REQUESTED_AT);

        assertThat(AttendanceApprovals.paidUnits(List.of(approved(ApprovalSubject.UNITS)))).isEqualByComparingTo("10.00");
        assertThat(AttendanceApprovals.paidUnits(List.of(selfApproved))).isEqualByComparingTo("12.50");
        // Rejected units are not paid: the day is credited with 0 units (plan §18 AN-4).
        assertThat(AttendanceApprovals.paidUnits(List.of(rejected(ApprovalSubject.UNITS)))).isEqualByComparingTo("0");
    }

    @Test
    void paidUnits_refusesADayWhoseUnitsArentDecided() {
        // The sweep asks only once unitsDecided is true; anything else is a bug in the caller.
        assertThatThrownBy(() -> AttendanceApprovals.paidUnits(List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> AttendanceApprovals.paidUnits(List.of(pending(ApprovalSubject.UNITS))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void isOverdue_onceAPendingRequestHasWaited24Hours() {
        assertThat(AttendanceApprovals.OVERDUE_AFTER).isEqualTo(Duration.ofHours(24));
        Instant dayAgo = NOW.minus(Duration.ofHours(24));

        assertThat(AttendanceApprovals.isOverdue(pending(ApprovalSubject.NORMAL_DAY, dayAgo), NOW)).isTrue();
        assertThat(AttendanceApprovals.isOverdue(pending(ApprovalSubject.NORMAL_DAY, dayAgo.plusSeconds(1)), NOW)).isFalse();
        assertThat(AttendanceApprovals.isOverdue(pending(ApprovalSubject.NORMAL_DAY, NOW.minus(Duration.ofDays(3))), NOW))
                .isTrue();
    }

    @Test
    void isOverdue_neverForADecidedRequest() {
        AttendanceApproval old = pending(ApprovalSubject.NORMAL_DAY, NOW.minus(Duration.ofDays(3)));
        old.approve(approverAdminId, NOW, null, null);

        assertThat(AttendanceApprovals.isOverdue(old, NOW)).isFalse();
    }

    // =================================================================================================================
    // views
    // =================================================================================================================

    @Test
    void view_showsEveryField_withTheActorsNamed() {
        AttendanceApproval units = withId(pending(ApprovalSubject.UNITS));
        units.approve(approverAdminId, NOW, null, new BigDecimal("10.00"));
        Map<UUID, String> names = Map.of(makerAdminId, "Maker Admin", approverAdminId, "Approver Admin");

        assertThat(AttendanceApprovals.view(units, names, NOW)).isEqualTo(new AttendanceApprovalView(units.getId(),
                attendanceId, ApprovalSubject.UNITS, ApprovalStatus.APPROVED,
                new ActorRef(makerAdminId, "Maker Admin", ActorType.ADMIN), REQUESTED_AT, null, null,
                new BigDecimal("12.50"), new BigDecimal("10.00"), null, null,
                new ActorRef(approverAdminId, "Approver Admin", ActorType.ADMIN), NOW, null, null, false));
    }

    @Test
    void view_aManualEntry_showsTheTimesEntered_andAnAdminWithNoNameAsUnknown() {
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY);

        AttendanceApprovalView view = AttendanceApprovals.view(entry, Map.of(), NOW);

        assertThat(view.requestedBy()).isEqualTo(new ActorRef(makerAdminId, "Unknown admin", ActorType.ADMIN));
        assertThat(view.enteredCheckInAt()).isEqualTo(Instant.parse("2026-12-01T03:30:00Z"));
        assertThat(view.enteredCheckOutAt()).isEqualTo(Instant.parse("2026-12-01T12:30:00Z"));
        assertThat(view.decidedBy()).isNull();
    }

    @Test
    void view_aWorkersPunchStillWaiting_hasNoActors_andShowsWhenItIsOverdue() {
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL, NOW.minus(Duration.ofHours(30)));

        AttendanceApprovalView view = AttendanceApprovals.view(late, Map.of(), NOW);

        assertThat(view.requestedBy()).isNull();
        assertThat(view.decidedBy()).isNull();
        assertThat(view.decidedAt()).isNull();
        assertThat(view.status()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(view.overdue()).isTrue();
    }

    @Test
    void view_aSystemApproval_isDecidedByTheSystem() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);
        overtime.systemApprove(NOW); // billing day (plan §18 AL-7, step 1h-4)

        AttendanceApprovalView view = AttendanceApprovals.view(overtime, Map.of(), NOW);

        assertThat(view.status()).isEqualTo(ApprovalStatus.SYSTEM_APPROVED);
        assertThat(view.decidedBy()).isEqualTo(ActorRef.SYSTEM);
        assertThat(view.decidedAt()).isEqualTo(NOW);
        assertThat(view.approvedMinutes()).isEqualTo(overtime.getRequestedMinutes());
    }

    @Test
    void view_aCancelledRequest_hasNoDecider() {
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL, NOW.minus(Duration.ofDays(2)));
        late.supersede(NOW);

        AttendanceApprovalView view = AttendanceApprovals.view(late, Map.of(), NOW);

        assertThat(view.status()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(view.decidedBy()).isNull();
        assertThat(view.supersededAt()).isEqualTo(NOW);
        assertThat(view.overdue()).isFalse();
    }

    @Test
    void views_listTheOldestRequestFirst_thenBySubject() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME, REQUESTED_AT);
        AttendanceApproval weekOff = pending(ApprovalSubject.WEEK_OFF_WORK, REQUESTED_AT.minus(Duration.ofHours(9)));
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL, REQUESTED_AT.minus(Duration.ofHours(9)));

        List<AttendanceApprovalView> views = AttendanceApprovals.views(List.of(overtime, weekOff, late), Map.of(), NOW);

        assertThat(views).extracting(AttendanceApprovalView::subject)
                .containsExactly(ApprovalSubject.LATE_ARRIVAL, ApprovalSubject.WEEK_OFF_WORK, ApprovalSubject.OVERTIME);
    }

    @Test
    void views_lookUpEveryActorsNameInOneQuery() {
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY);
        AttendanceApproval overtime = approved(ApprovalSubject.OVERTIME);
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);
        when(adminActorLookup.findNames(Set.of(makerAdminId, approverAdminId)))
                .thenReturn(Map.of(makerAdminId, "Maker Admin", approverAdminId, "Approver Admin"));

        List<AttendanceApprovalView> views = approvals.views(List.of(entry, overtime, late), NOW);

        verify(adminActorLookup).findNames(Set.of(makerAdminId, approverAdminId));
        assertThat(views).hasSize(3);
        assertThat(views).filteredOn(view -> view.subject() == ApprovalSubject.MANUAL_ENTRY).singleElement()
                .satisfies(view -> assertThat(view.requestedBy().name()).isEqualTo("Maker Admin"));
        assertThat(views).filteredOn(view -> view.subject() == ApprovalSubject.OVERTIME).singleElement()
                .satisfies(view -> assertThat(view.decidedBy().name()).isEqualTo("Approver Admin"));
    }

    @Test
    void views_ofNothing_lookUpNothing() {
        assertThat(approvals.views(List.of(), NOW)).isEmpty();

        verifyNoInteractions(adminActorLookup);
    }

    @Test
    void adminIds_areTheMakersAndDecidersThatExist() {
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY);
        AttendanceApproval overtime = approved(ApprovalSubject.OVERTIME);
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);

        assertThat(AttendanceApprovals.adminIds(List.of(entry, overtime, late)))
                .containsExactlyInAnyOrder(makerAdminId, approverAdminId);
        assertThat(AttendanceApprovals.adminIds(List.of(late))).isEmpty();
    }
}
