package in.anytimework.atwbackend.masterdata.application;

import in.anytimework.atwbackend.masterdata.api.admin.dto.DesignationResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.UpdateDesignationStatutorySettingsRequest;
import in.anytimework.atwbackend.masterdata.domain.Designation;
import in.anytimework.atwbackend.masterdata.domain.DesignationIndustryRepository;
import in.anytimework.atwbackend.masterdata.domain.DesignationRepository;
import in.anytimework.atwbackend.masterdata.domain.IndustryRepository;
import in.anytimework.atwbackend.masterdata.domain.SkillCategoryRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link DesignationService#updateStatutorySettings} -
 * mirrors {@code MinimumWageRateServiceTest}'s style/structure for a service rule that doesn't need a real
 * database to verify. Lives in this exact package (not a sub-package) because both
 * {@code DesignationService}'s constructor and {@code MasterDataImageSupport} are package-private -
 * same reasoning as {@code MinimumWageRateServiceTest} living alongside {@code MinimumWageRateService}.
 *
 * <p>Authorization (Super-Admin only, not {@code designation.edit}) is deliberately NOT covered here -
 * {@code @PreAuthorize} is controller-level method security that a plain unit test of the service
 * bypasses entirely; see {@code DesignationStatutorySettingsAuthorizationIntegrationTest} for that.</p>
 */
class DesignationServiceTest {

    private final DesignationRepository designations = mock(DesignationRepository.class);
    private final DesignationIndustryRepository designationIndustries = mock(DesignationIndustryRepository.class);
    private final IndustryRepository industries = mock(IndustryRepository.class);
    private final SkillCategoryRepository skillCategories = mock(SkillCategoryRepository.class);
    private final MasterDataImageSupport images = mock(MasterDataImageSupport.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private DesignationService service() {
        return new DesignationService(designations, designationIndustries, industries, skillCategories, images, transactionManager);
    }

    private UUID givenAnExistingDesignation() {
        UUID id = UUID.randomUUID();
        Designation designation = new Designation("Helper");
        when(designations.findById(id)).thenReturn(Optional.of(designation));
        when(designations.save(any())).thenAnswer(inv -> inv.getArgument(0));
        return id;
    }

    // ---- success: full replace of all four fields, including turning contributions off -----------

    @Test
    void updateStatutorySettings_success_turnsContributionsOffAndSetsACap() {
        UUID id = givenAnExistingDesignation();

        DesignationResponse response = service().updateStatutorySettings(id,
                new UpdateDesignationStatutorySettingsRequest(false, false, false, new BigDecimal("25000.00")));

        assertThat(response.pfEnabled()).isFalse();
        assertThat(response.esicEnabled()).isFalse();
        assertThat(response.gratuityEnabled()).isFalse();
        assertThat(response.maxDailyGrossPayCap()).isEqualByComparingTo("25000.00");
        verify(designations).save(any());
    }

    @Test
    void updateStatutorySettings_success_defaultsRemainTrueAndCapNull_whenExplicitlySentThatWay() {
        UUID id = givenAnExistingDesignation();

        DesignationResponse response = service().updateStatutorySettings(id,
                new UpdateDesignationStatutorySettingsRequest(true, true, true, null));

        assertThat(response.pfEnabled()).isTrue();
        assertThat(response.esicEnabled()).isTrue();
        assertThat(response.gratuityEnabled()).isTrue();
        assertThat(response.maxDailyGrossPayCap()).isNull();
    }

    // ---- rejects a non-positive maxDailyGrossPayCap, before ever saving ----------------------------

    @Test
    void updateStatutorySettings_rejectsAZeroMaxDailyGrossPayCap() {
        UUID id = givenAnExistingDesignation();

        assertThatThrownBy(() -> service().updateStatutorySettings(id,
                new UpdateDesignationStatutorySettingsRequest(true, true, true, BigDecimal.ZERO)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("greater than zero");

        verify(designations, never()).save(any());
    }

    @Test
    void updateStatutorySettings_rejectsANegativeMaxDailyGrossPayCap() {
        UUID id = givenAnExistingDesignation();

        assertThatThrownBy(() -> service().updateStatutorySettings(id,
                new UpdateDesignationStatutorySettingsRequest(true, true, true, new BigDecimal("-100.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("greater than zero");

        verify(designations, never()).save(any());
    }

    // ---- unknown id ---------------------------------------------------------------------------------

    @Test
    void updateStatutorySettings_unknownId_throwsResourceNotFound() {
        when(designations.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().updateStatutorySettings(UUID.randomUUID(),
                new UpdateDesignationStatutorySettingsRequest(true, true, true, null)))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(designations, never()).save(any());
    }
}
