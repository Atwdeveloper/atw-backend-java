package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record StatutoryVersionResponse(
        UUID id,
        LocalDate effectiveFrom,
        @Schema(description = "ACTIVE (in force or scheduled) or CANCELLED (a future change that was cancelled).")
        StatutoryVersionStatus status,
        @Schema(description = "false = the whole category is inactive from this date.")
        boolean categoryActive,
        EligibilityRule eligibilityRule,
        @Schema(nullable = true) BigDecimal wageLimit,
        EligibilityPeriod eligibilityPeriod,
        boolean applyFiftyPercentRule,
        boolean lateNotice,
        String reason,
        Instant createdAt,
        @Schema(description = "Who made the change (\"System\" for the starting data).")
        ActorRef createdBy,
        @Schema(description = "Every row of the category in this version, in display order.")
        List<StatutoryRowResponse> rows
) {
    public static StatutoryVersionResponse from(StatutoryVersionView v) {
        return new StatutoryVersionResponse(v.id(), v.effectiveFrom(), v.status(), v.categoryActive(),
                v.eligibilityRule(), v.wageLimit(), v.eligibilityPeriod(), v.applyFiftyPercentRule(), v.lateNotice(),
                v.reason(), v.createdAt(), v.createdBy(), v.rows().stream().map(StatutoryRowResponse::from).toList());
    }
}
