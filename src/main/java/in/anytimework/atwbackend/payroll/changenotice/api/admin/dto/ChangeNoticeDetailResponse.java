package in.anytimework.atwbackend.payroll.changenotice.api.admin.dto;

import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeDetailView;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeView;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeStatus;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One payroll change notice with the companies it told (see {@link ChangeNoticeDetailView}, payroll redesign step 2d):
 * the fields of {@link ChangeNoticeResponse}, plus {@code recipients}. Empty fields are left out of the JSON.
 */
public record ChangeNoticeDetailResponse(
        UUID id,
        @Schema(description = "STATUTORY_VERSION, PAYROLL_SETTING, MINIMUM_WAGE_RATE or VACANCY_PAY_CHANGE.",
                example = "PAYROLL_SETTING")
        ChangeSourceKind sourceKind,
        @Schema(description = "The changed row the notice is about.")
        UUID sourceId,
        @Schema(description = "CHANGE, REMINDER or WITHDRAWN.", example = "REMINDER")
        ChangeNoticeKind noticeKind,
        @Schema(example = "Payroll setting change: GST")
        String title,
        @Schema(example = "2027-04-01")
        LocalDate effectiveFrom,
        boolean lateNotice,
        @Schema(description = "PENDING or DONE.", example = "DONE")
        ChangeNoticeStatus status,
        @Schema(example = "2")
        int companiesNotified,
        @Schema(nullable = true, example = "Queued 2 emails.")
        String lastSummary,
        Instant createdAt,
        @Schema(nullable = true)
        Instant completedAt,
        @Schema(description = "The companies told, by company name: the owner email the notice went to (as it was "
                + "then) and when the email was queued.")
        List<Recipient> recipients
) {

    /** One company told. */
    public record Recipient(
            UUID companyId,
            @Schema(description = "The company's name when it was told.", example = "Acme Facility Services")
            String companyName,
            @Schema(description = "The company owner's email the notice went to, as it was then.",
                    example = "owner@acme.example")
            String email,
            @Schema(description = "How many of the company's running vacancies the change touched.", example = "3")
            int vacancyCount,
            @Schema(description = "When the email was queued in the outbox (it is sent right after).")
            Instant queuedAt
    ) {
    }

    public static ChangeNoticeDetailResponse from(ChangeNoticeDetailView detail) {
        ChangeNoticeView view = detail.notice();
        return new ChangeNoticeDetailResponse(view.id(), view.sourceKind(), view.sourceId(), view.noticeKind(),
                view.title(), view.effectiveFrom(), view.lateNotice(), view.status(), view.companiesNotified(),
                view.lastSummary(), view.createdAt(), view.completedAt(),
                detail.recipients().stream()
                        .map(r -> new Recipient(r.companyId(), r.companyName(), r.email(), r.vacancyCount(),
                                r.queuedAt()))
                        .toList());
    }
}
