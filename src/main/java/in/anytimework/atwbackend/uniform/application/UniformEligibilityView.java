package in.anytimework.atwbackend.uniform.application;

import java.time.Instant;

/**
 * The worker's own uniform-program progress - requirement #2's "progress tracker" data ("3 more days
 * worked -&gt; uniform"), same kind of nudge card as the bonus/gratuity countdown. Reusable as-is by a
 * future worker-portal read endpoint once worker-portal auth exists (see the implementation plan).
 */
public record UniformEligibilityView(
        long daysWorked,
        int daysRequiredForFirstFree,
        boolean firstFreeUnlocked,
        Instant firstEligibleAt,
        int freeUnitsPerYear,
        long freeUnitsUsedThisYear,
        long freeUnitsRemainingThisYear
) {
}
