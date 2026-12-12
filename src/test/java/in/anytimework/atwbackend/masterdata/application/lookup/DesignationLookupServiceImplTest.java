package in.anytimework.atwbackend.masterdata.application.lookup;

import in.anytimework.atwbackend.masterdata.domain.Designation;
import in.anytimework.atwbackend.masterdata.domain.DesignationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for cross-module designation lookups (no Spring, no real DB) - specifically that
 * {@code skillCategoryId} (added for the vacancy module's wage-rate resolution) is mapped straight
 * through from {@link Designation}, present or absent, by both {@link DesignationLookupService#get}
 * and {@link DesignationLookupService#list}.
 */
class DesignationLookupServiceImplTest {

    private final DesignationRepository designations = mock(DesignationRepository.class);
    private final DesignationLookupServiceImpl service = new DesignationLookupServiceImpl(designations);

    @Test
    void get_mapsSkillCategoryId_whenAssigned() {
        UUID id = UUID.randomUUID();
        UUID skillCategoryId = UUID.randomUUID();
        Designation designation = new Designation("Helper");
        designation.assignSkillCategory(skillCategoryId);
        when(designations.findById(id)).thenReturn(Optional.of(designation));

        DesignationSummary result = service.get(id);

        assertThat(result.name()).isEqualTo("Helper");
        assertThat(result.skillCategoryId()).isEqualTo(skillCategoryId);
    }

    @Test
    void get_mapsNullSkillCategoryId_whenNeverAssigned() {
        UUID id = UUID.randomUUID();
        Designation designation = new Designation("Supervisor");
        when(designations.findById(id)).thenReturn(Optional.of(designation));

        DesignationSummary result = service.get(id);

        assertThat(result.skillCategoryId()).isNull();
    }

    @Test
    void list_mapsSkillCategoryIdForEveryDesignation() {
        UUID skillCategoryId = UUID.randomUUID();
        Designation withCategory = new Designation("Helper");
        withCategory.assignSkillCategory(skillCategoryId);
        Designation withoutCategory = new Designation("Supervisor");
        when(designations.findAllByOrderByName()).thenReturn(List.of(withCategory, withoutCategory));

        List<DesignationSummary> result = service.list();

        assertThat(result).extracting(DesignationSummary::skillCategoryId)
                .containsExactly(skillCategoryId, null);
    }

    // ---- getExisting ----

    @Test
    void getExisting_omitsAnyIdThatDoesNotResolve_insteadOfThrowing() {
        UUID foundId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        Designation designation = new Designation("Helper");
        ReflectionTestUtils.setField(designation, "id", foundId);
        when(designations.findAllById(List.of(foundId, missingId))).thenReturn(List.of(designation));

        Map<UUID, DesignationSummary> result = service.getExisting(List.of(foundId, missingId));

        assertThat(result).hasSize(1);
        assertThat(result.get(foundId).name()).isEqualTo("Helper");
        assertThat(result).doesNotContainKey(missingId);
    }

    @Test
    void getExisting_returnsEmptyMap_whenNoneExist() {
        UUID id = UUID.randomUUID();
        when(designations.findAllById(List.of(id))).thenReturn(List.of());

        Map<UUID, DesignationSummary> result = service.getExisting(List.of(id));

        assertThat(result).isEmpty();
    }
}
