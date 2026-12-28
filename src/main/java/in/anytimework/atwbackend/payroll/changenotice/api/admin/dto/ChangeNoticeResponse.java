package in.anytimework.atwbackend.payroll.changenotice.api.admin.dto;

import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeView;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeStatus;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One payroll change notice on the change-notices list (see {@link ChangeNoticeView}, payroll redesign step 2d): an
 * email to the owners of the companies a statutory, Payroll Settings, minimum wage or vacancy pay terms change (step
 * 2e) affects. Empty fields are left out of the JSON.
 */
public record ChangeNoticeResponse(
        UUID id,
        @Schema(description = "What kind of change it is about: STATUTORY_VERSION (a statutory category version), "
                + "PAYROLL_SETTING (a Payroll Settings value), MINIMUM_WAGE_RATE (a minimum wage rate) or "
                + "VACANCY_PAY_CHANGE (a Super Admin's pay terms change of running vacancies).",
                example = "STATUTORY_VERSION")
        ChangeSourceKind sourceKind,
        @Schema(description = "The changed row: the statutory category version, Payroll Settings row, minimum wage "
                + "rate or pay terms change the notice is about.")
        UUID sourceId,
        @Schema(description = "CHANGE (sent when the change was saved), REMINDER (sent a few days before it starts) or "
                + "WITHDRAWN (sent when the change was cancelled before its date).", example = "CHANGE")
        ChangeNoticeKind noticeKind,
        @Schema(description = "What the change is, in a few words; the email's subject starts with it.",
                example = "Statutory change: ESIC")
        String title,
        @Schema(description = "The date the change starts (or was due to start).", example = "2027-04-01")
        LocalDate effectiveFrom,
        @Schema(description = "Whether the change was saved as a late government notice (for a date that had already "
                + "started): told after the fact, never reminded.")
        boolean lateNotice,
        @Schema(description = "PENDING while the notice is going out (a run that failed for a company stays PENDING "
                + "and is tried again), DONE once every affected company was handled.", example = "DONE")
        ChangeNoticeStatus status,
        @Schema(description = "How many companies were emailed.", example = "4")
        int companiesNotified,
        @Schema(description = "What the last run did, in plain words. Left out before the first run ends.",
                nullable = true, example = "Queued 4 emails; 1 affected company has no active owner to email.")
        String lastSummary,
        @Schema(description = "When the notice was started.")
        Instant createdAt,
        @Schema(description = "When it went out. Left out while PENDING.", nullable = true)
        Instant completedAt
) {

    public static ChangeNoticeResponse from(ChangeNoticeView view) {
        return new ChangeNoticeResponse(view.id(), view.sourceKind(), view.sourceId(), view.noticeKind(), view.title(),
                view.effectiveFrom(), view.lateNotice(), view.status(), view.companiesNotified(), view.lastSummary(),
                view.createdAt(), view.completedAt());
    }
}
