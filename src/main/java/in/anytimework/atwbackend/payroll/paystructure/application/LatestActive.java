package in.anytimework.atwbackend.payroll.paystructure.application;

import java.time.LocalDate;
import java.util.Objects;

/**
 * The ACTIVE version of this structure with the latest effective date (design D5). Activate needs it because a new
 * version must start strictly after it: otherwise "the version in force on a date" could disagree with "the version
 * activated last".
 */
public record LatestActive(int versionNo, LocalDate effectiveFrom) {

    public LatestActive {
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
    }
}
