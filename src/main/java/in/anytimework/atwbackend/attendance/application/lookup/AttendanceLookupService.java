package in.anytimework.atwbackend.attendance.application.lookup;

import java.util.Collection;
import java.util.UUID;

/**
 * The single, read-only cross-module lookup into this module's attendance facts - currently just one
 * method, added for the uniform module's free-uniform-eligibility computation (requirement #1's "7 days
 * worked" threshold). Added fresh rather than reaching into {@code attendance.domain} directly - this
 * codebase's standing module-boundary rule: call the owner's published service by id, never touch another
 * module's entity/repository.
 */
public interface AttendanceLookupService {

    /**
     * Count of DISTINCT calendar days with status {@code PRESENT}, summed across every given
     * {@code vacancyApplicationId} - the "days worked" figure the uniform module's free-uniform threshold
     * counts against, lifetime-cumulative across all of a worker's assignments (a worker holding multiple
     * concurrent assignments is not double-counted per assignment - each distinct date counts once
     * overall, since a worker cannot physically work two assignments the same calendar day in a way that
     * should double their progress toward one personal, ATW-priced benefit). A manual entry still waiting for its
     * decision doesn't count yet (payroll redesign step 1h-2: it may be rejected, and a rejected one is an absence).
     * Returns 0 for an empty collection, never queries.
     */
    long countDistinctWorkedDays(Collection<UUID> vacancyApplicationIds);
}
