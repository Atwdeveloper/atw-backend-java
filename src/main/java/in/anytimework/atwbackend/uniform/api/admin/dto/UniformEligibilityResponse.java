package in.anytimework.atwbackend.uniform.api.admin.dto;

import java.time.Instant;

public record UniformEligibilityResponse(
        long daysWorked,
        int daysRequiredForFirstFree,
        boolean firstFreeUnlocked,
        Instant firstEligibleAt,
        int freeUnitsPerYear,
        long freeUnitsUsedThisYear,
        long freeUnitsRemainingThisYear
) {
}
