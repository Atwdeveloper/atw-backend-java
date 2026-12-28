package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.partner.domain.PartnerAddress;
import in.anytimework.atwbackend.shared.persistence.DistinctColumnValues;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Options for the partner list's state/city filter dropdowns: only states and cities that at least one partner
 * address actually uses, never the whole masterdata list (same idea as {@code CompanyFilterOptionsService}).
 * Partners are never deleted, so - unlike company - no "is the parent still visible" condition is needed.
 */
@Service
public class PartnerFilterOptionsService {

    private final EntityManager entityManager;
    private final GeographyLookupService geography;

    PartnerFilterOptionsService(EntityManager entityManager, GeographyLookupService geography) {
        this.entityManager = entityManager;
        this.geography = geography;
    }

    @Transactional(readOnly = true)
    public PartnerFilterOptionsView get() {
        Set<UUID> stateIds = Set.copyOf(DistinctColumnValues.of(entityManager, PartnerAddress.class,
                "address.stateId", UUID.class));
        Set<UUID> cityIds = Set.copyOf(DistinctColumnValues.of(entityManager, PartnerAddress.class,
                "address.cityId", UUID.class));
        List<StateSummary> states = geography.listStates().stream().filter(s -> stateIds.contains(s.id())).toList();
        List<CitySummary> cities = cityIds.isEmpty() ? List.of() : geography.listCitiesByIds(cityIds);
        return new PartnerFilterOptionsView(states, cities);
    }
}
