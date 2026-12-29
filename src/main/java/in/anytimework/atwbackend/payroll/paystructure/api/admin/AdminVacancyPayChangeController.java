package in.anytimework.atwbackend.payroll.paystructure.api.admin;

import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.BreakLockRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.CancelPayChangeRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.MovePayTermsRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayChangePreviewResponse;
import in.anytimework.atwbackend.payroll.paystructure.application.PayChangeResultView;
import in.anytimework.atwbackend.payroll.paystructure.application.PayChangeView;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangeQueryService;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangeService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The Super Admin's changes to running vacancies' locked pay terms (payroll redesign step 2e, plan §18 AW-1 to AW-4,
 * D11): move one vacancy, or every running vacancy of a type, to a newer Pay Structure version; break one vacancy's
 * lock to set some company values; see a saved change; cancel it before its date. Thin: {@link VacancyPayChangeService}
 * holds every rule and {@link VacancyPayChangeQueryService} reads a saved change. Every endpoint is Super Admin only,
 * because a change moves the pay of running vacancies whose companies already agreed their terms.
 *
 * <p>The save, read and cancel responses are the services' records as they are ({@link PayChangeResultView},
 * {@link PayChangeView}): they hold no entity. The previews map theirs to {@link PayChangePreviewResponse}, so their
 * {@code impact} has the documented type every 2d preview's has.</p>
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll")
@Tag(name = "Payroll - Vacancy pay terms changes", description = "The Super Admin's changes to running vacancies' "
        + "locked pay terms: move one vacancy, or every running vacancy of a type, to a newer ACTIVE Pay Structure "
        + "version, or break one vacancy's lock to set some of its company values, from a date (tomorrow or later, "
        + "IST). Each has a preview that saves nothing; saving runs every check again. Days before the date keep their "
        + "terms. A saved change can be cancelled before its date. Rule problems come back as 422 "
        + "`BUSINESS_RULE_VIOLATION` with `fieldErrors` (`effectiveFrom`, `payStructureVersionId`, `reason`, "
        + "`values[2].value` ...).")
public class AdminVacancyPayChangeController {

    private final VacancyPayChangeService changeService;
    private final VacancyPayChangeQueryService changeQueries;
    private final CurrentAdmin currentAdmin;

    public AdminVacancyPayChangeController(VacancyPayChangeService changeService,
                                           VacancyPayChangeQueryService changeQueries, CurrentAdmin currentAdmin) {
        this.changeService = changeService;
        this.changeQueries = changeQueries;
        this.currentAdmin = currentAdmin;
    }

    @PostMapping("/vacancies/pay-terms/move/preview")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Preview a move to a newer Pay Structure version", description = """
            **Super Admin only.** Saves nothing; the reason is not needed.

            What moving the locked pay terms of one running vacancy (`scope: VACANCY` with `vacancyId`), or of \
            every running vacancy of the version's type (`scope: TYPE`, no `vacancyId`: published, ending on or \
            after `effectiveFrom`, with or without workers), to the ACTIVE version `payStructureVersionId` from \
            `effectiveFrom` would do. Only payroll's terms change (the version and the company values); the \
            vacancy's own fields (pay rate, shift, dates) stay.

            Company values stay where the new version still lets the company set them, in the same unit and inside \
            its limits; otherwise the new version's default applies (`valueChanges` says which values change and \
            why). The new terms are quoted on `effectiveFrom`: a legal limit (Bonus, EL), overtime allowed with no \
            Overtime Pay or overtime out of reach blocks the vacancy (`outcome: SKIP`, `skipReason: BLOCKED`, \
            `blocks`); a minimum-wage failure blocks only when the change causes it (when the vacancy's current \
            terms fail it on that day too, it is a warning: the automatic top-up pays the gap); the gross pay cap \
            works as at publish (`GROSS_PAY_CAP_ENFORCEMENT`). A value that goes down, Overtime hours that go up or \
            a component dropped only add a warning.

            A vacancy is skipped, with its reason, when it is on another Pay Structure, already on that version or \
            a newer one, or when `effectiveFrom` is not after its latest period's start (a change already saved from \
            that date or later must be cancelled first). `vacancies` lists at most 200 rows (CHANGE first, then \
            SKIP, each by vacancy code; `vacanciesCut` says rows were left out); the counts cover every vacancy. \
            `money` is the change per day of the companies' bills (with GST) and the workers' wages, exact for up \
            to 200 changing vacancies. `impact` counts the vacancies, workers and companies the change reaches.

            Refused before anything is worked out: 422 when `effectiveFrom` is not after today, the version is a \
            draft (`payStructureVersionId`) or starts after `effectiveFrom`, or the one vacancy isn't running on \
            `effectiveFrom`; 404 when the version doesn't exist or the vacancy has no pay terms; 400 when \
            `vacancyId` doesn't fit the scope.""")
    public ApiResponse<PayChangePreviewResponse> previewMove(@Valid @RequestBody MovePayTermsRequest request) {
        return ApiResponse.ok(PayChangePreviewResponse.from(changeService.previewMove(request.toCommand())));
    }

    @PostMapping("/vacancies/pay-terms/move")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Move to a newer Pay Structure version", description = """
            **Super Admin only.**

            Runs every check of the preview again and saves the vacancies that still pass, all in one \
            transaction: one new pay terms period per vacancy from `effectiveFrom` (kind MOVE, with the reason, \
            the admin, its complete values and the new terms' quote), one change (`changeId`) listing every changed \
            and skipped vacancy, and the workers assigned today to each changed vacancy, recorded to be told (no \
            worker message is sent yet). Days before `effectiveFrom` keep the old terms.

            Refused (422): no `reason`; `effectiveFrom` not after today; for one vacancy, its skip reason on the \
            field to fix (`effectiveFrom` when the date is not after its latest period's start or a change is \
            already saved from that date or later; `payStructureVersionId` when it is already on that version or \
            a newer one, or on another Pay Structure; one `fieldErrors` entry per block); for a type, "Nothing to \
            move" with one entry per skip reason. 409 when the vacancy's pay terms changed while saving (preview \
            again); a type move skips such vacancies (`CHANGED_WHILE_SAVING`) and is a 409 only when none is left.

            Right after the save, the owner of each company with a changed vacancy is emailed (one email per \
            company, and a reminder a few days before the date); `GET /api/v1/admin/payroll/change-notices` shows \
            who was told. The reason is internal: it is not emailed.""")
    public ApiResponse<PayChangeResultView> move(@Valid @RequestBody MovePayTermsRequest request) {
        return ApiResponse.ok(changeService.move(request.toCommand(), currentAdmin.requireId()));
    }

    @PostMapping("/vacancies/{vacancyId}/pay-terms/break-lock/preview")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Preview a lock break", description = """
            **Super Admin only.** Saves nothing; the reason is not needed.

            What setting `values` (1 to 20 company values of the vacancy's current Pay Structure version) from \
            `effectiveFrom` would do: one new period on the same version, every other value as it is. Only company \
            choices can be set, inside the version's company limits (to go outside them, activate a new version \
            and move the vacancy); Overtime Pay's `startsAfterHours` can be set too; Festival Pay can't (each company \
            festival sets its own multiplier, step 2f). `GET /api/v1/admin/payroll/vacancies/{vacancyId}/pay-terms` says which \
            values are `breakable`, with their limits.

            The new terms go through the same checks as a move (blocks, the minimum-wage rule, the gross pay cap, \
            warnings for lowered pay), and `money` gives the change per day.

            Refused: 422 when a value can't be set (`fieldErrors` `values[i].componentId`, `values[i].value`, \
            `values[i].startsAfterHours`), when `effectiveFrom` is not after today, when the vacancy isn't running \
            on `effectiveFrom`, or when the new terms can't be quoted; 404 when the vacancy has no pay terms.""")
    public ApiResponse<PayChangePreviewResponse> previewBreak(@PathVariable UUID vacancyId,
                                                              @Valid @RequestBody BreakLockRequest request) {
        return ApiResponse.ok(PayChangePreviewResponse.from(changeService.previewBreak(request.toCommand(vacancyId))));
    }

    @PostMapping("/vacancies/{vacancyId}/pay-terms/break-lock")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Break a vacancy's lock", description = """
            **Super Admin only.**

            Runs every check of the preview again and saves, in one transaction, one new period on the vacancy's \
            version from `effectiveFrom` (kind LOCK_BREAK, with the reason, the admin, its complete values and the \
            new terms' quote), one change (`changeId`) and the workers to tell. Days before `effectiveFrom` keep \
            the old values. The companies are emailed as for a move.

            Refused (422) as the preview, plus: no `reason`; `effectiveFrom` not after the vacancy's latest \
            period's start, or a change already saved from that date or later (cancel it first); a block (one \
            `fieldErrors` entry each). 409 when its pay terms changed while saving (preview again).""")
    public ApiResponse<PayChangeResultView> breakLock(@PathVariable UUID vacancyId,
                                                      @Valid @RequestBody BreakLockRequest request) {
        return ApiResponse.ok(changeService.breakLock(request.toCommand(vacancyId), currentAdmin.requireId()));
    }

    @GetMapping("/vacancies/pay-terms/changes/{changeId}")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "One saved pay terms change", description = """
            **Super Admin only.**

            A saved move or lock break: its scope, the version moved to (`versionNo`), date, reason, who saved it \
            and when, its counts, every changed vacancy (versions, workers, value changes, warnings) and every \
            skipped one (with its reason) as saved, and whether it was cancelled (who, when, why). A SCHEDULED \
            period of `GET .../vacancies/{vacancyId}/pay-terms` names its change as `changeId`. 404 when no change \
            has this id.""")
    public ApiResponse<PayChangeView> change(@PathVariable UUID changeId) {
        return ApiResponse.ok(changeQueries.view(changeId));
    }

    @PostMapping("/vacancies/pay-terms/changes/{changeId}/cancel")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Cancel a pay terms change before its date", description = """
            **Super Admin only.**

            Only a change whose date is still ahead. Its periods are deleted (they were never used for pay), and \
            the change is kept with `status: CANCELLED`, who cancelled it, when and why. The companies emailed \
            about it are told it is withdrawn.

            Refused (422): no `reason`; already cancelled; its date has come (make a new change instead); a later \
            change is saved for one of its vacancies (cancel that one first). 404 when no change has this id.""")
    public ApiResponse<PayChangeView> cancel(@PathVariable UUID changeId,
                                             @Valid @RequestBody CancelPayChangeRequest request) {
        return ApiResponse.ok(changeService.cancel(changeId, request.reason(), currentAdmin.requireId()));
    }
}
