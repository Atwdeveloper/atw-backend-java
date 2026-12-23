package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One version of a statutory category: its rules from {@code effectiveFrom}, and every row in display order.
 * {@code createdBy} is who made the change ("System" for the starting data).
 */
public record StatutoryVersionView(
        UUID id,
        LocalDate effectiveFrom,
        StatutoryVersionStatus status,
        boolean categoryActive,
        EligibilityRule eligibilityRule,
        BigDecimal wageLimit,
        EligibilityPeriod eligibilityPeriod,
        boolean applyFiftyPercentRule,
        boolean lateNotice,
        String reason,
        Instant createdAt,
        ActorRef createdBy,
        List<StatutoryRowView> rows
) {
}
