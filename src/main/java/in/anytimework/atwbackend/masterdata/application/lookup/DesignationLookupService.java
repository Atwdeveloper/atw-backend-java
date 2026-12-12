package in.anytimework.atwbackend.masterdata.application.lookup;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Public, read-only API of designation reference data. Other modules (vacancy, worker, agent, ...)
 * depend on this narrow type, never on {@code DesignationService} directly.
 */
public interface DesignationLookupService {

    List<DesignationSummary> list();

    DesignationSummary get(UUID id);

    /**
     * Batch lookup for whatever of {@code ids} currently exist - omits any id that doesn't resolve
     * instead of throwing, mirroring {@code CompanyLookupService#getExisting}'s identical reasoning: a
     * caller resolving many ids at once can't have one missing designation poison a shared read
     * transaction the way calling {@link #get} per-id in a loop would.
     */
    Map<UUID, DesignationSummary> getExisting(Collection<UUID> ids);

    boolean exists(UUID id);
}
