package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link PartnerCommissionRuleService}'s business rules.
 * The database-level guarantees (case-insensitive unique name, one default, CHECK constraints) are proven
 * separately against real Postgres in {@code PartnerCommissionRuleIntegrationTest}.
 */
class PartnerCommissionRuleServiceTest {

    private final PartnerCommissionRuleRepository rules = mock(PartnerCommissionRuleRepository.class);

    private PartnerCommissionRuleService service() {
        return new PartnerCommissionRuleService(rules);
    }

    private static PartnerCommissionRule aRule(String name) {
        return new PartnerCommissionRule(name, null, new BigDecimal("10.00"), new BigDecimal("10.00"), null);
    }

    private static CreatePartnerCommissionRuleCommand createCommand(String name, String company, String worker) {
        return new CreatePartnerCommissionRuleCommand(name, "  ", new BigDecimal(company), new BigDecimal(worker),
                new BigDecimal("25000.00"));
    }

    // ---- create() ----------------------------------------------------------------------------------

    @Test
    void create_success_savesAnActiveNonDefaultRule_withTrimmedNameAndBlankDescriptionAsNull() {
        when(rules.existsByNameIgnoreCase("Standard")).thenReturn(false);
        when(rules.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PartnerCommissionRuleView view = service().create(createCommand("  Standard  ", "10.00", "10.00"));

        assertThat(view.name()).isEqualTo("Standard");
        assertThat(view.description()).isNull();
        assertThat(view.companySharePercent()).isEqualByComparingTo("10.00");
        assertThat(view.workerSharePercent()).isEqualByComparingTo("10.00");
        assertThat(view.monthlyCapPerCompany()).isEqualByComparingTo("25000.00");
        assertThat(view.defaultRule()).isFalse();
        assertThat(view.status()).isEqualTo(ActiveStatus.ACTIVE);
    }

    @Test
    void create_totalShareExactly100_isAllowed() {
        when(rules.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PartnerCommissionRuleView view = service().create(createCommand("All of it", "60.00", "40.00"));

        assertThat(view.companySharePercent().add(view.workerSharePercent())).isEqualByComparingTo("100");
    }

    @Test
    void create_totalShareAbove100_isRejectedAsValidationError_andNothingIsSaved() {
        assertThatThrownBy(() -> service().create(createCommand("Too generous", "60.00", "40.01")))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("must not exceed 100")
                .hasMessageContaining("100.01");

        verify(rules, never()).save(any());
    }

    @Test
    void create_nameAlreadyTakenIgnoringCase_isRejectedAsConflict() {
        when(rules.existsByNameIgnoreCase("STANDARD")).thenReturn(true);

        assertThatThrownBy(() -> service().create(createCommand("STANDARD", "10.00", "10.00")))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already exists");

        verify(rules, never()).save(any());
    }

    // ---- update() ----------------------------------------------------------------------------------

    @Test
    void update_changesOnlyTheLabels_neverTheCommercialTerms() {
        PartnerCommissionRule rule = aRule("Old name");
        UUID id = UUID.randomUUID();
        when(rules.findById(id)).thenReturn(Optional.of(rule));
        when(rules.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        PartnerCommissionRuleView view = service().update(id, new UpdatePartnerCommissionRuleCommand(" New name ", " Note "));

        assertThat(view.name()).isEqualTo("New name");
        assertThat(view.description()).isEqualTo("Note");
        assertThat(view.companySharePercent()).isEqualByComparingTo("10.00");
        assertThat(view.workerSharePercent()).isEqualByComparingTo("10.00");
    }

    @Test
    void update_nameTakenByAnotherRule_isRejectedAsConflict() {
        UUID id = UUID.randomUUID();
        when(rules.findById(id)).thenReturn(Optional.of(aRule("Mine")));
        when(rules.existsByNameIgnoreCaseAndIdNot("Theirs", id)).thenReturn(true);

        assertThatThrownBy(() -> service().update(id, new UpdatePartnerCommissionRuleCommand("Theirs", null)))
                .isInstanceOf(ConflictException.class);

        verify(rules, never()).saveAndFlush(any());
    }

    @Test
    void update_unknownId_throwsResourceNotFound() {
        when(rules.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), new UpdatePartnerCommissionRuleCommand("X", null)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- makeDefault() -----------------------------------------------------------------------------

    @Test
    void makeDefault_switchesTheOldDefaultOffAndFlushesIt_beforeSwitchingTheNewOneOn() {
        PartnerCommissionRule oldDefault = aRule("Old default");
        oldDefault.markAsDefault();
        PartnerCommissionRule newDefault = aRule("New default");
        UUID id = UUID.randomUUID();
        when(rules.findByIdForUpdate(id)).thenReturn(Optional.of(newDefault));
        when(rules.findByDefaultRuleTrue()).thenReturn(Optional.of(oldDefault));
        when(rules.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        PartnerCommissionRuleView view = service().makeDefault(id);

        assertThat(view.defaultRule()).isTrue();
        assertThat(oldDefault.isDefaultRule()).isFalse();
        // The old default must reach the database first, or the one-default unique index would reject the switch.
        InOrder order = inOrder(rules);
        order.verify(rules).saveAndFlush(oldDefault);
        order.verify(rules).saveAndFlush(newDefault);
    }

    @Test
    void makeDefault_whenNoDefaultExistsYet_justMarksThisRule() {
        PartnerCommissionRule rule = aRule("First");
        UUID id = UUID.randomUUID();
        when(rules.findByIdForUpdate(id)).thenReturn(Optional.of(rule));
        when(rules.findByDefaultRuleTrue()).thenReturn(Optional.empty());
        when(rules.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service().makeDefault(id).defaultRule()).isTrue();
    }

    @Test
    void makeDefault_onTheCurrentDefault_changesNothing() {
        PartnerCommissionRule rule = aRule("Already default");
        rule.markAsDefault();
        UUID id = UUID.randomUUID();
        when(rules.findByIdForUpdate(id)).thenReturn(Optional.of(rule));

        assertThat(service().makeDefault(id).defaultRule()).isTrue();

        verify(rules, never()).findByDefaultRuleTrue();
        verify(rules, never()).saveAndFlush(any());
    }

    @Test
    void makeDefault_onAnInactiveRule_isRejectedAsBusinessRule() {
        PartnerCommissionRule rule = aRule("Retired");
        rule.deactivate();
        UUID id = UUID.randomUUID();
        when(rules.findByIdForUpdate(id)).thenReturn(Optional.of(rule));

        assertThatThrownBy(() -> service().makeDefault(id))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Only an ACTIVE");

        assertThat(rule.isDefaultRule()).isFalse();
        verify(rules, never()).saveAndFlush(any());
    }

    @Test
    void makeDefault_unknownId_throwsResourceNotFound() {
        when(rules.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().makeDefault(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- updateStatus() ----------------------------------------------------------------------------

    @Test
    void updateStatus_deactivatingTheDefaultRule_isRejectedAsBusinessRule() {
        PartnerCommissionRule rule = aRule("Default");
        rule.markAsDefault();
        UUID id = UUID.randomUUID();
        when(rules.findByIdForUpdate(id)).thenReturn(Optional.of(rule));

        assertThatThrownBy(() -> service().updateStatus(id, ActiveStatus.INACTIVE))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot be deactivated");

        assertThat(rule.getStatus()).isEqualTo(ActiveStatus.ACTIVE);
        verify(rules, never()).saveAndFlush(any());
    }

    @Test
    void updateStatus_deactivatesANonDefaultRule_andCanReactivateIt() {
        PartnerCommissionRule rule = aRule("Seasonal");
        UUID id = UUID.randomUUID();
        when(rules.findByIdForUpdate(id)).thenReturn(Optional.of(rule));
        when(rules.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service().updateStatus(id, ActiveStatus.INACTIVE).status()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(service().updateStatus(id, ActiveStatus.ACTIVE).status()).isEqualTo(ActiveStatus.ACTIVE);
    }

    @Test
    void updateStatus_activatingTheDefaultRule_isAllowed() {
        PartnerCommissionRule rule = aRule("Default");
        rule.markAsDefault();
        UUID id = UUID.randomUUID();
        when(rules.findByIdForUpdate(id)).thenReturn(Optional.of(rule));
        when(rules.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service().updateStatus(id, ActiveStatus.ACTIVE).status()).isEqualTo(ActiveStatus.ACTIVE);
    }

    @Test
    void updateStatus_unknownId_throwsResourceNotFound() {
        when(rules.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().updateStatus(UUID.randomUUID(), ActiveStatus.INACTIVE))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
