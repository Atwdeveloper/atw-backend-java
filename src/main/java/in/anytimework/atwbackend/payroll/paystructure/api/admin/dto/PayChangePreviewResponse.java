package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.changenotice.api.admin.dto.ChangeImpactResponse;
import in.anytimework.atwbackend.payroll.paystructure.application.PayChangeMoney;
import in.anytimework.atwbackend.payroll.paystructure.application.PayChangePreviewView;
import in.anytimework.atwbackend.payroll.paystructure.application.PayChangeVacancyRow;
import in.anytimework.atwbackend.payroll.paystructure.application.SkipCount;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/**
 * The move and lock break previews as the API shows them (payroll redesign step 2e): {@link PayChangePreviewView} with
 * its {@code impact} mapped to {@link ChangeImpactResponse}, the type every 2d preview's {@code impact} has, so the
 * OpenAPI document gives the same panel one documented type.
 */
@Schema(description = "What a pay terms change would do. Saves nothing; saving runs every check again, so a preview "
        + "never has to come first and never blocks the save.")
public record PayChangePreviewResponse(
        @Schema(description = "MOVE or LOCK_BREAK.") VacancyPayChangeKind kind,
        @Schema(description = "VACANCY or TYPE; a lock break is always VACANCY.") VacancyPayChangeScope scope,
        @Schema(description = "The first day of the new terms.", example = "2027-04-01") LocalDate effectiveFrom,
        @Schema(nullable = true, description = "The version a move puts the vacancies on; absent for a lock break.")
        PayChangePreviewView.Target target,
        @Schema(description = "Who and what the change touches: the changing vacancies, their workers today and their "
                + "companies. Saving emails those companies' owners (while change notices are on).")
        ChangeImpactResponse impact,
        @Schema(description = "The change per day in money.") PayChangeMoney money,
        @Schema(description = "The vacancies that would get a new period.", example = "12") int toChange,
        @Schema(description = "The vacancies that would stay as they are.", example = "3") int skipped,
        @Schema(description = "The different workers assigned today to the changing vacancies: saving records them "
                + "to be told.", example = "85")
        int workersToNotify,
        @Schema(description = "The skipped vacancies counted by reason.") List<SkipCount> skippedByReason,
        @Schema(description = "At most 200 rows: the changing vacancies first, then the skipped ones, each by vacancy "
                + "code.")
        List<PayChangeVacancyRow> vacancies,
        @Schema(description = "True when rows were left out of `vacancies` (the counts stay complete).")
        boolean vacanciesCut,
        @Schema(description = "What the preview and the save do, in plain sentences (the money's own notes are in "
                + "`money.notes`).")
        List<String> notes
) {

    public static PayChangePreviewResponse from(PayChangePreviewView v) {
        return new PayChangePreviewResponse(v.kind(), v.scope(), v.effectiveFrom(), v.target(),
                ChangeImpactResponse.from(v.impact()), v.money(), v.toChange(), v.skipped(), v.workersToNotify(),
                v.skippedByReason(), v.vacancies(), v.vacanciesCut(), v.notes());
    }
}
