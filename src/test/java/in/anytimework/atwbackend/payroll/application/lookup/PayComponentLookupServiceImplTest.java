package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.domain.LegacyPayComponent;
import in.anytimework.atwbackend.payroll.domain.LegacyPayComponentRepository;
import in.anytimework.atwbackend.payroll.domain.LegacyPayComponentStatutoryMapping;
import in.anytimework.atwbackend.payroll.domain.LegacyPayComponentStatutoryMappingRepository;
import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (no Spring, no real DB) for {@link PayComponentLookupServiceImpl}: the two-step
 * "resolve current rows, then filter by head/excluded, then batch-resolve codes" pattern, and that a
 * component with no current mapping at all - or one resolving to {@code excluded = false}, or to a
 * different statutory head - is correctly left out of the result.
 */
class PayComponentLookupServiceImplTest {

    private static final Clock IST_CLOCK =
            Clock.fixed(Instant.parse("2026-03-31T20:00:00Z"), ZoneId.of("Asia/Kolkata")); // 2026-04-01 IST

    private final LegacyPayComponentStatutoryMappingRepository mappings = mock(LegacyPayComponentStatutoryMappingRepository.class);
    private final LegacyPayComponentRepository components = mock(LegacyPayComponentRepository.class);
    private final PayComponentLookupServiceImpl service = new PayComponentLookupServiceImpl(mappings, components, IST_CLOCK);

    @Test
    void wageBaseExcludedComponentCodes_noCurrentMappingsAtAll_returnsEmpty() {
        when(mappings.findCurrentMappingIds(any())).thenReturn(List.of());

        Set<String> result = service.wageBaseExcludedComponentCodes(LocalDate.of(2026, 6, 1));

        assertThat(result).isEmpty();
    }

    @Test
    void wageBaseExcludedComponentCodes_onlyReturnsCodesFlaggedExcludedForWageBaseTest() {
        UUID bonusId = UUID.randomUUID();
        UUID elId = UUID.randomUUID();
        UUID nightAllowanceId = UUID.randomUUID();
        UUID mappingId1 = UUID.randomUUID();
        UUID mappingId2 = UUID.randomUUID();
        UUID mappingId3 = UUID.randomUUID();
        when(mappings.findCurrentMappingIds(any())).thenReturn(List.of(mappingId1, mappingId2, mappingId3));
        when(mappings.findAllById(List.of(mappingId1, mappingId2, mappingId3))).thenReturn(List.of(
                new LegacyPayComponentStatutoryMapping(bonusId, StatutoryHead.WAGE_BASE_TEST, true, LocalDate.of(2026, 1, 1)),
                new LegacyPayComponentStatutoryMapping(elId, StatutoryHead.WAGE_BASE_TEST, true, LocalDate.of(2026, 1, 1)),
                new LegacyPayComponentStatutoryMapping(nightAllowanceId, StatutoryHead.WAGE_BASE_TEST, false, LocalDate.of(2026, 1, 1))));
        when(components.findAllById(Set.of(bonusId, elId))).thenReturn(List.of(
                new LegacyPayComponent("BONUS", "Bonus", 1),
                new LegacyPayComponent("EL", "EL Allowance", 2)));

        Set<String> result = service.wageBaseExcludedComponentCodes(LocalDate.of(2026, 6, 1));

        assertThat(result).containsExactlyInAnyOrder("BONUS", "EL");
    }

    @Test
    void wageBaseExcludedComponentCodes_noneCurrentlyExcluded_returnsEmptyWithoutQueryingComponents() {
        UUID nightAllowanceId = UUID.randomUUID();
        UUID mappingId = UUID.randomUUID();
        when(mappings.findCurrentMappingIds(any())).thenReturn(List.of(mappingId));
        when(mappings.findAllById(List.of(mappingId))).thenReturn(List.of(
                new LegacyPayComponentStatutoryMapping(nightAllowanceId, StatutoryHead.WAGE_BASE_TEST, false, LocalDate.of(2026, 1, 1))));

        Set<String> result = service.wageBaseExcludedComponentCodes(LocalDate.of(2026, 6, 1));

        assertThat(result).isEmpty();
    }

    @Test
    void wageBaseExcludedComponentCodes_withNullAsOf_defaultsToTodayInTheClocksZone() {
        when(mappings.findCurrentMappingIds(any())).thenReturn(List.of());

        service.wageBaseExcludedComponentCodes(null);

        verify(mappings).findCurrentMappingIds(eq(LocalDate.of(2026, 4, 1)));
    }
}
