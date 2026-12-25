package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersion;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponent;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRate;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRateRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRepository;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Turns saved statutory versions into {@link StatutoryVersionView}s: the one mapping {@link StatutoryService} (the
 * Statutory Components screens) and {@link StatutoryVersionReader} (payroll's late-notice arrears, step 2a-3) share, so
 * a version reads the same everywhere. Runs in the caller's transaction.
 */
@Component
class StatutoryVersionViews {

    private final StatutoryComponentRateRepository rates;
    private final StatutoryComponentRepository components;
    private final AdminActorLookupService adminActorLookup;

    StatutoryVersionViews(StatutoryComponentRateRepository rates, StatutoryComponentRepository components,
                          AdminActorLookupService adminActorLookup) {
        this.rates = rates;
        this.components = components;
        this.adminActorLookup = adminActorLookup;
    }

    /**
     * Views of several versions, in the given order, in three batch queries whatever the count (rates, the rows'
     * display order, the admins' names) - no N+1.
     */
    Map<UUID, StatutoryVersionView> viewsById(Collection<StatutoryCategoryVersion> shown) {
        if (shown.isEmpty()) {
            return Map.of();
        }
        List<StatutoryComponentRate> allRates = rates.findByStatutoryCategoryVersionIdIn(
                shown.stream().map(StatutoryCategoryVersion::getId).toList());
        Map<UUID, Integer> order = allRates.isEmpty() ? Map.of() : components.findByIdIn(
                        allRates.stream().map(StatutoryComponentRate::getStatutoryComponentId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(StatutoryComponent::getId, StatutoryComponent::getDisplayOrder));
        Map<UUID, List<StatutoryRowView>> rowsByVersion = new HashMap<>();
        allRates.stream().collect(Collectors.groupingBy(StatutoryComponentRate::getStatutoryCategoryVersionId))
                .forEach((versionId, list) -> rowsByVersion.put(versionId, rowViews(list, order)));

        Set<UUID> adminIds = ActorRefs.parseableAdminIds(shown.stream().map(StatutoryCategoryVersion::getCreatedBy).toList());
        Map<UUID, String> adminNames = adminIds.isEmpty() ? Map.of() : adminActorLookup.findNames(adminIds);

        Map<UUID, StatutoryVersionView> result = new LinkedHashMap<>();
        for (StatutoryCategoryVersion v : shown) {
            result.put(v.getId(), new StatutoryVersionView(v.getId(), v.getEffectiveFrom(), v.getStatus(),
                    v.isCategoryActive(), v.getEligibilityRule(), v.getWageLimit(), v.getEligibilityPeriod(),
                    v.isApplyFiftyPercentRule(), v.isLateNotice(), v.getReason(), v.getCreatedAt(),
                    ActorRefs.fromAuditString(v.getCreatedBy(), adminNames),
                    rowsByVersion.getOrDefault(v.getId(), List.of())));
        }
        return result;
    }

    /** One version's rows in display order, with the age rule's target named as it is in that same version. */
    private static List<StatutoryRowView> rowViews(List<StatutoryComponentRate> versionRates, Map<UUID, Integer> order) {
        Map<UUID, String> names = versionRates.stream().collect(
                Collectors.toMap(StatutoryComponentRate::getStatutoryComponentId, StatutoryComponentRate::getName));
        return versionRates.stream()
                .sorted(Comparator.comparingInt(r -> order.getOrDefault(r.getStatutoryComponentId(), Integer.MAX_VALUE)))
                .map(r -> new StatutoryRowView(r.getStatutoryComponentId(), r.getId(),
                        order.getOrDefault(r.getStatutoryComponentId(), 0), r.getName(), r.getPaidBy(),
                        r.getReportField(), r.isActive(), r.getRatePercent(), r.getWageCeiling(),
                        r.getStopAtAge(), r.getMoveToComponentId(),
                        r.getMoveToComponentId() == null ? null : names.get(r.getMoveToComponentId()),
                        r.getRounding()))
                .toList();
    }
}
