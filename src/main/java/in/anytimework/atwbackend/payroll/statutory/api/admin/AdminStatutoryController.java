package in.anytimework.atwbackend.payroll.statutory.api.admin;

import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.CreateStatutoryCategoryRequest;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.StatutoryCategoryResponse;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.StatutoryChangeResponse;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.StatutoryPreviewResponse;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.StatutoryRowRequest;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.StatutoryVersionRequest;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.StatutoryVersionResponse;
import in.anytimework.atwbackend.payroll.statutory.application.CreateStatutoryCategoryCommand;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryProposal;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Payroll Setup → Statutory Components (plan §4.2, §10). Thin: maps requests to commands and views to responses;
 * {@link StatutoryService} holds every rule. Reads need {@code payroll.setup_view}; every change is Super Admin
 * only, because it changes the law for every company at once.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/statutory-categories")
@Tag(name = "Payroll Setup - Statutory", description = "ONE global copy of the statutory law (EPF, ESIC, Gratuity, "
        + "and categories a Super Admin adds). Every change is a new version of the whole category from a date; a "
        + "version is never edited, and only a future one can be cancelled. Rule problems come back as 422 "
        + "`BUSINESS_RULE_VIOLATION` with one `fieldErrors` entry per problem (field paths such as "
        + "`rows[2].ratePercent`).")
public class AdminStatutoryController {

    private final StatutoryService statutoryService;

    public AdminStatutoryController(StatutoryService statutoryService) {
        this.statutoryService = statutoryService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "List statutory categories", description = """
            **Permission:** `payroll.setup_view`.

            One entry per category (tab order) with the version in force on `asOf` (default: today, IST) and the \
            changes scheduled after it. Each version carries every row in display order.""")
    public ApiResponse<List<StatutoryCategoryResponse>> list(
            @Parameter(description = "Show the law in force on this date (default today).")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ApiResponse.ok(statutoryService.listCategories(asOf).stream().map(StatutoryCategoryResponse::from).toList());
    }

    @GetMapping("/{id}/versions")
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "A category's history", description = """
            **Permission:** `payroll.setup_view`.

            Every version, newest date first, cancelled changes included (`status: CANCELLED`), with who made \
            each change, when and why.""")
    public ApiResponse<List<StatutoryVersionResponse>> history(@PathVariable UUID id) {
        return ApiResponse.ok(statutoryService.history(id).stream().map(StatutoryVersionResponse::from).toList());
    }

    @PostMapping
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Create a statutory category", description = """
            **Super Admin only.**

            A new category with its first version and one or more rows. It starts OFF in every Pay Structure. \
            The code must be new (capital letters, digits, _); the name must be new (case and spaces ignored); \
            every row name must be unused in every other category. The first version must be active, and its \
            date must be in the future unless `lateNotice`. An age rule can only point at a row that already \
            exists, so add it in a later change.""")
    public ApiResponse<StatutoryChangeResponse> create(@Valid @RequestBody CreateStatutoryCategoryRequest request) {
        CreateStatutoryCategoryCommand command = new CreateStatutoryCategoryCommand(request.code(), request.name(),
                toProposal(request.firstVersion()));
        return ApiResponse.ok(StatutoryChangeResponse.from(statutoryService.createCategory(command)));
    }

    @PostMapping("/{id}/versions/preview")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Impact preview of a change", description = """
            **Super Admin only.** Saves nothing.

            Runs exactly the same checks as Save (422 with the problem list if any fail), then returns: what \
            changes in plain words, the warnings, and every row worked out on a sample monthly base \
            (`sampleMonthlyBase`, default 10000) before and after - e.g. switching off Admin Charges saves the \
            company ₹50 a month on ₹10,000. The sample is simple: no age rules, no 50% add-back, no caps across \
            companies.

            `impact` says who and what the change touches: the running vacancies (published, ending on or after \
            the change's date) whose Pay Structure and designation have the category switched on, their workers \
            assigned today and their companies (the top 10 by workers); `statutoryMoney`, the monthly money \
            worked out from last month's credits (each row's amount × new rate ÷ old rate, moved when Paid by \
            changes; what it leaves out is listed in `notEstimated`); and for a late notice `alreadyCredited`, the \
            credits already made from its date. Saving the change emails the owner of each company counted.""")
    public ApiResponse<StatutoryPreviewResponse> preview(
            @PathVariable UUID id,
            @Parameter(description = "Monthly base for the sample (above 0). Default 10000.")
            @RequestParam(required = false) BigDecimal sampleMonthlyBase,
            @Valid @RequestBody StatutoryVersionRequest request) {
        return ApiResponse.ok(StatutoryPreviewResponse.from(
                statutoryService.preview(id, toProposal(request), sampleMonthlyBase)));
    }

    @PostMapping("/{id}/versions")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Change from a date", description = """
            **Super Admin only.**

            Saves a new version of the whole category: rules plus EVERY row (list each existing row once by \
            `componentId`; switch a row off instead of leaving it out; a row without `componentId` is new). A \
            row's name, Paid by and report field can change too; earlier credits keep the old values.

            Rules: a future date (from tomorrow, IST), or a past/today date only with `lateNotice` (never \
            before the category's first version); one live version per date; rate 0-100% (a new row above \
            0); wage ceiling above 0; an age rule names another existing row of the same category paid by the \
            same side, which stays active; at least one active row while the category is active; row names \
            unique across all categories. Warnings (never blocking) come back in `warnings`.

            A late notice that only changes rates gets arrears: right after the save, payroll posts one \
            correction credit per credit already made for its dates (saved base × the rate difference), and \
            checks again every night; any other change to credits already made is settled by hand (the \
            warning says which, and `GET /api/v1/admin/payroll/late-notices` shows the progress).

            Right after the save, the owner of each company with a running vacancy the change touches is emailed \
            (a late notice too); `GET /api/v1/admin/payroll/change-notices` shows who was told.""")
    public ApiResponse<StatutoryChangeResponse> changeFromDate(@PathVariable UUID id,
                                                               @Valid @RequestBody StatutoryVersionRequest request) {
        return ApiResponse.ok(StatutoryChangeResponse.from(statutoryService.changeFromDate(id, toProposal(request))));
    }

    @DeleteMapping("/{id}/versions/{versionId}")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Cancel a future change", description = """
            **Super Admin only.**

            Only a change whose date is still ahead, and never the category's only version. The version is kept \
            with `status: CANCELLED` (audit trail) and its date is free again. A version already in force can't \
            be cancelled - replace it with a newer change. The companies that were emailed about the change are \
            told it is withdrawn.""")
    public ApiResponse<StatutoryChangeResponse> cancel(@PathVariable UUID id, @PathVariable UUID versionId) {
        return ApiResponse.ok(StatutoryChangeResponse.from(statutoryService.cancelFutureVersion(id, versionId)));
    }

    private static StatutoryProposal toProposal(StatutoryVersionRequest r) {
        StatutorySnapshot snapshot = new StatutorySnapshot(r.categoryActive(), r.eligibilityRule(), r.wageLimit(),
                r.eligibilityPeriod(), r.applyFiftyPercentRule(),
                r.rows().stream().map(AdminStatutoryController::toRow).toList());
        return new StatutoryProposal(r.effectiveFrom(), Boolean.TRUE.equals(r.lateNotice()), r.reason(), snapshot);
    }

    private static StatutorySnapshot.Row toRow(StatutoryRowRequest r) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }
}
