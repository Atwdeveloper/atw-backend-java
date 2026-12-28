package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignment;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignmentRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRuleCount;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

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
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for {@link PartnerRuleAssignmentService}: future-dated changes, cancellation, preview and bulk apply. */
class PartnerRuleAssignmentServiceTest {

    /** Today is 23 Dec 2026 (IST). */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 23);
    private static final LocalDate TOMORROW = TODAY.plusDays(1);
    private static final UUID PARTNER_ID = UUID.randomUUID();

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerRuleAssignmentRepository assignments = mock(PartnerRuleAssignmentRepository.class);
    private final PartnerCommissionRuleRepository rules = mock(PartnerCommissionRuleRepository.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);

    private Partner partner;
    private PartnerCommissionRule standard;
    private PartnerCommissionRule gold;

    private PartnerRuleAssignmentService service() {
        return new PartnerRuleAssignmentService(partners, assignments, rules, currentAdmin, adminActorLookup, CLOCK,
                mock(PlatformTransactionManager.class));
    }

    private static PartnerCommissionRule rule(String name) {
        PartnerCommissionRule rule = new PartnerCommissionRule(name, null, new BigDecimal("10.00"),
                new BigDecimal("10.00"), null);
        ReflectionTestUtils.setField(rule, "id", UUID.randomUUID());
        return rule;
    }

    private static PartnerRuleAssignment assignment(UUID ruleId, LocalDate from) {
        PartnerRuleAssignment assignment = new PartnerRuleAssignment(PARTNER_ID, ruleId, from, "r", null);
        ReflectionTestUtils.setField(assignment, "id", UUID.randomUUID());
        return assignment;
    }

    @BeforeEach
    void setUp() {
        partner = PartnerTestData.partner("PRT0000001", "Ravi", "9876543210", "ravi@example.com", null);
        ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
        when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        when(partners.existsById(PARTNER_ID)).thenReturn(true);
        standard = rule("Standard");
        gold = rule("Gold");
        when(rules.findById(standard.getId())).thenReturn(Optional.of(standard));
        when(rules.findById(gold.getId())).thenReturn(Optional.of(gold));
        when(rules.findAllById(anySet())).thenReturn(List.of(standard, gold));
        when(adminActorLookup.findNames(anySet())).thenReturn(Map.of());
        when(currentAdmin.id()).thenReturn(Optional.empty());
        when(assignments.saveAndFlush(any(PartnerRuleAssignment.class))).thenAnswer(inv -> {
            PartnerRuleAssignment a = inv.getArgument(0);
            if (a.getId() == null) {
                ReflectionTestUtils.setField(a, "id", UUID.randomUUID());
            }
            return a;
        });
        // The partner is on Standard since registration.
        when(assignments.findFirstByPartnerIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any())).thenReturn(Optional.of(assignment(standard.getId(), TODAY.minusDays(30))));
    }

    // ---- assign() ----------------------------------------------------------------------------------

    @Test
    void assign_futureDate_createsAnUpcomingChange() {
        PartnerRuleAssignmentView view = service().assign(PARTNER_ID,
                new AssignPartnerRuleCommand(gold.getId(), TOMORROW, "  Upgrade  "));

        assertThat(view.commissionRuleId()).isEqualTo(gold.getId());
        assertThat(view.commissionRuleName()).isEqualTo("Gold");
        assertThat(view.effectiveFrom()).isEqualTo(TOMORROW);
        assertThat(view.state()).isEqualTo(PartnerRuleAssignmentState.UPCOMING);
        assertThat(view.reason()).isEqualTo("Upgrade");
    }

    @Test
    void assign_todayOrEarlier_isRejected() {
        assertThatThrownBy(() -> service().assign(PARTNER_ID, new AssignPartnerRuleCommand(gold.getId(), TODAY, "x")))
                .isInstanceOf(ValidationException.class).hasMessageContaining("future date");
        verify(assignments, never()).saveAndFlush(any());
    }

    @Test
    void assign_inactiveRule_isRefused() {
        gold.deactivate();

        assertThatThrownBy(() -> service().assign(PARTNER_ID, new AssignPartnerRuleCommand(gold.getId(), TOMORROW, "x")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("ACTIVE");
    }

    @Test
    void assign_unknownRule_isAValidationError() {
        UUID unknown = UUID.randomUUID();
        when(rules.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().assign(PARTNER_ID, new AssignPartnerRuleCommand(unknown, TOMORROW, "x")))
                .isInstanceOf(ValidationException.class).hasMessage("Unknown commission rule.");
    }

    @Test
    void assign_secondChangeOnTheSameDate_isConflict() {
        when(assignments.findByPartnerIdAndStatusAndEffectiveFrom(PARTNER_ID, ActiveStatus.ACTIVE, TOMORROW))
                .thenReturn(Optional.of(assignment(gold.getId(), TOMORROW)));

        assertThatThrownBy(() -> service().assign(PARTNER_ID, new AssignPartnerRuleCommand(standard.getId(), TOMORROW, "x")))
                .isInstanceOf(ConflictException.class).hasMessageContaining("Cancel that change first");
    }

    @Test
    void assign_ruleTheyAreAlreadyOnThatDay_isRefused() {
        assertThatThrownBy(() -> service().assign(PARTNER_ID, new AssignPartnerRuleCommand(standard.getId(), TOMORROW, "x")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already on this commission rule");
    }

    @Test
    void assign_terminatedPartner_isRefused() {
        partner.changeStatus(PartnerStatus.ACTIVE, null, CLOCK.instant());
        partner.changeStatus(PartnerStatus.TERMINATED, "exit", CLOCK.instant());

        assertThatThrownBy(() -> service().assign(PARTNER_ID, new AssignPartnerRuleCommand(gold.getId(), TOMORROW, "x")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("TERMINATED");
    }

    // ---- cancel() ----------------------------------------------------------------------------------

    @Test
    void cancel_upcomingChange_marksItCancelled() {
        PartnerRuleAssignment upcoming = assignment(gold.getId(), TOMORROW);
        when(assignments.findByIdAndPartnerId(upcoming.getId(), PARTNER_ID)).thenReturn(Optional.of(upcoming));

        PartnerRuleAssignmentView view = service().cancel(PARTNER_ID, upcoming.getId(), " Mistake ");

        assertThat(view.state()).isEqualTo(PartnerRuleAssignmentState.CANCELLED);
        assertThat(upcoming.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(upcoming.getCancelReason()).isEqualTo("Mistake");
        assertThat(upcoming.getCancelledAt()).isEqualTo(CLOCK.instant());
    }

    @Test
    void cancel_changeThatAlreadyStarted_isRefused() {
        PartnerRuleAssignment started = assignment(standard.getId(), TODAY);
        when(assignments.findByIdAndPartnerId(started.getId(), PARTNER_ID)).thenReturn(Optional.of(started));

        assertThatThrownBy(() -> service().cancel(PARTNER_ID, started.getId(), "x"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not started yet");
    }

    @Test
    void cancel_alreadyCancelled_isRefused() {
        PartnerRuleAssignment cancelled = assignment(gold.getId(), TOMORROW);
        cancelled.cancel("first", null, CLOCK.instant());
        when(assignments.findByIdAndPartnerId(cancelled.getId(), PARTNER_ID)).thenReturn(Optional.of(cancelled));

        assertThatThrownBy(() -> service().cancel(PARTNER_ID, cancelled.getId(), "again"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already cancelled");
    }

    @Test
    void cancel_assignmentOfAnotherPartner_isNotFound() {
        UUID someoneElses = UUID.randomUUID();
        when(assignments.findByIdAndPartnerId(someoneElses, PARTNER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().cancel(PARTNER_ID, someoneElses, "x"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- list() ------------------------------------------------------------------------------------

    @Test
    void list_labelsEachEntry_currentPastUpcomingCancelled() {
        PartnerRuleAssignment past = assignment(standard.getId(), TODAY.minusDays(60));
        PartnerRuleAssignment current = assignment(gold.getId(), TODAY.minusDays(5));
        PartnerRuleAssignment upcoming = assignment(standard.getId(), TODAY.plusDays(10));
        PartnerRuleAssignment cancelled = assignment(gold.getId(), TODAY.plusDays(20));
        cancelled.cancel("no", null, CLOCK.instant());
        when(assignments.findByPartnerIdOrderByEffectiveFromDescCreatedAtDesc(PARTNER_ID))
                .thenReturn(List.of(cancelled, upcoming, current, past));

        List<PartnerRuleAssignmentView> timeline = service().list(PARTNER_ID);

        assertThat(timeline).extracting(PartnerRuleAssignmentView::state).containsExactly(
                PartnerRuleAssignmentState.CANCELLED, PartnerRuleAssignmentState.UPCOMING,
                PartnerRuleAssignmentState.CURRENT, PartnerRuleAssignmentState.PAST);
        assertThat(timeline.get(2).commissionRuleName()).isEqualTo("Gold");
    }

    // ---- previewImpact() / applyToPartners() -------------------------------------------------------

    private static PartnerRuleCount count(UUID ruleId, long partnerCount) {
        return new PartnerRuleCount() {
            @Override
            public UUID getRuleId() {
                return ruleId;
            }

            @Override
            public Long getPartnerCount() {
                return partnerCount;
            }
        };
    }

    @Test
    void previewImpact_splitsEligiblePartnersIntoMoveAlreadyAndConflicts() {
        when(partners.countByStatusNot(PartnerStatus.TERMINATED)).thenReturn(10L);
        when(assignments.countPartnersByRuleOn(TOMORROW, "TERMINATED"))
                .thenReturn(List.of(count(standard.getId(), 7), count(gold.getId(), 3)));
        when(assignments.countSameDateConflicts(TOMORROW, gold.getId(), "TERMINATED")).thenReturn(2L);

        PartnerRuleImpactView impact = service().previewImpact(gold.getId(), TOMORROW);

        assertThat(impact.eligiblePartners()).isEqualTo(10);
        assertThat(impact.alreadyOnRule()).isEqualTo(3);
        assertThat(impact.sameDateConflicts()).isEqualTo(2);
        assertThat(impact.willMove()).isEqualTo(5);
        assertThat(impact.currentRules()).extracting(PartnerRuleImpactView.CurrentRuleCount::ruleName)
                .containsExactly("Standard", "Gold");
    }

    @Test
    void previewImpact_unknownRule_isNotFound_andPastDate_isRejected() {
        UUID unknown = UUID.randomUUID();
        when(rules.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().previewImpact(unknown, TOMORROW)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service().previewImpact(gold.getId(), TODAY)).isInstanceOf(ValidationException.class);
    }

    @Test
    void applyToPartners_countsEveryOutcome_andKeepsGoingAfterAFailure() {
        UUID toMove = partnerWithId(PartnerStatus.ACTIVE);
        UUID alreadyOnGold = partnerWithId(PartnerStatus.SUSPENDED);
        UUID sameDateOtherRule = partnerWithId(PartnerStatus.PENDING_APPROVAL);
        UUID terminatedMeanwhile = partnerWithId(PartnerStatus.TERMINATED);
        UUID racing = partnerWithId(PartnerStatus.ACTIVE);
        UUID vanished = UUID.randomUUID();
        when(partners.findByIdForUpdate(vanished)).thenReturn(Optional.empty());
        when(partners.findIdsByStatusNot(PartnerStatus.TERMINATED))
                .thenReturn(List.of(toMove, alreadyOnGold, sameDateOtherRule, terminatedMeanwhile, racing, vanished));

        when(assignments.findFirstByPartnerIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                alreadyOnGold, ActiveStatus.ACTIVE, TOMORROW)).thenReturn(Optional.of(assignment(gold.getId(), TODAY)));
        when(assignments.findByPartnerIdAndStatusAndEffectiveFrom(sameDateOtherRule, ActiveStatus.ACTIVE, TOMORROW))
                .thenReturn(Optional.of(assignment(standard.getId(), TOMORROW)));
        when(assignments.saveAndFlush(org.mockito.ArgumentMatchers.argThat(a -> a != null && racing.equals(a.getPartnerId()))))
                .thenThrow(new DataIntegrityViolationException("uq_partner_rule_assignment_active_date"));

        PartnerRuleApplyResult result = service().applyToPartners(gold.getId(), TOMORROW, " FY terms ");

        assertThat(result.processedPartners()).isEqualTo(6);
        assertThat(result.assigned()).isEqualTo(1);
        assertThat(result.alreadyOnRule()).isEqualTo(1);
        assertThat(result.skippedSameDateConflicts()).isEqualTo(1);
        assertThat(result.skippedTerminated()).isEqualTo(1);
        assertThat(result.failures()).extracting(f -> f.id()).containsExactlyInAnyOrder(racing, vanished);
        verify(assignments).saveAndFlush(org.mockito.ArgumentMatchers.argThat(a ->
                a != null && toMove.equals(a.getPartnerId()) && "FY terms".equals(a.getReason())));
    }

    private UUID partnerWithId(PartnerStatus status) {
        Partner p = PartnerTestData.partner("PRT" + UUID.randomUUID().toString().substring(0, 7), "P", "9000000000", "p@example.com", null);
        UUID id = UUID.randomUUID();
        ReflectionTestUtils.setField(p, "id", id);
        if (status == PartnerStatus.SUSPENDED || status == PartnerStatus.TERMINATED || status == PartnerStatus.ACTIVE) {
            p.changeStatus(PartnerStatus.ACTIVE, null, CLOCK.instant());
        }
        if (status == PartnerStatus.SUSPENDED || status == PartnerStatus.TERMINATED) {
            p.changeStatus(status, "x", CLOCK.instant());
        }
        when(partners.findByIdForUpdate(id)).thenReturn(Optional.of(p));
        return id;
    }

    @Test
    void applyToPartners_inactiveRule_isRefusedBeforeTouchingAnyPartner() {
        gold.deactivate();

        assertThatThrownBy(() -> service().applyToPartners(gold.getId(), TOMORROW, "x"))
                .isInstanceOf(BusinessRuleException.class);
        verify(partners, never()).findIdsByStatusNot(any());
    }
}
