package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.domain.LegacyPayComponent;
import in.anytimework.atwbackend.payroll.domain.LegacyPayComponentRepository;
import in.anytimework.atwbackend.payroll.domain.LegacyPayComponentStatutoryMapping;
import in.anytimework.atwbackend.payroll.domain.LegacyPayComponentStatutoryMappingRepository;
import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
class PayComponentLookupServiceImpl implements PayComponentLookupService {

    private final LegacyPayComponentStatutoryMappingRepository mappings;
    private final LegacyPayComponentRepository components;
    private final Clock clock;

    PayComponentLookupServiceImpl(LegacyPayComponentStatutoryMappingRepository mappings,
                                  LegacyPayComponentRepository components, Clock clock) {
        this.mappings = mappings;
        this.components = components;
        this.clock = clock;
    }

    @Override
    public Set<String> wageBaseExcludedComponentCodes(LocalDate asOf) {
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);

        // Resolve the single CURRENT row for every (component, head) pair first - "excluded" belongs to
        // whichever row is current for that pair, so it cannot be pushed into the id-resolution query
        // itself (same two-step pattern as PayrollRateService.listCurrent/MinimumWageRateRepository's
        // own two-dimension precedent - see LegacyPayComponentStatutoryMappingRepository's own Javadoc).
        List<UUID> currentIds = mappings.findCurrentMappingIds(effectiveAsOf);
        if (currentIds.isEmpty()) {
            return Set.of();
        }

        Set<UUID> excludedComponentIds = mappings.findAllById(currentIds).stream()
                .filter(m -> m.getStatutoryHead() == StatutoryHead.WAGE_BASE_TEST && m.isExcluded())
                .map(LegacyPayComponentStatutoryMapping::getPayComponentId)
                .collect(Collectors.toSet());
        if (excludedComponentIds.isEmpty()) {
            return Set.of();
        }

        // Bulk-resolved (one findAllById call, never one lookup per component) - same N+1-avoidance
        // convention as every other batch-name-resolution in this codebase (e.g. VacancyService's company
        // name resolution).
        return components.findAllById(excludedComponentIds).stream()
                .map(LegacyPayComponent::getCode)
                .collect(Collectors.toSet());
    }
}
