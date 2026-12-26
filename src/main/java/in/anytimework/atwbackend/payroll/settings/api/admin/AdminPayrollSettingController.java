package in.anytimework.atwbackend.payroll.settings.api.admin;

import in.anytimework.atwbackend.payroll.settings.api.admin.dto.PayrollSettingChangeResponse;
import in.anytimework.atwbackend.payroll.settings.api.admin.dto.PayrollSettingPreviewResponse;
import in.anytimework.atwbackend.payroll.settings.api.admin.dto.PayrollSettingResponse;
import in.anytimework.atwbackend.payroll.settings.api.admin.dto.PayrollSettingRowResponse;
import in.anytimework.atwbackend.payroll.settings.api.admin.dto.ScheduleSettingChangeRequest;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingService;
import in.anytimework.atwbackend.payroll.settings.application.ScheduleSettingChangeCommand;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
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

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Payroll Setup → Payroll Settings (plan §4.4, §10). Thin: maps requests to commands and views to responses;
 * {@link PayrollSettingService} holds every rule. Reads need {@code payroll.setup_view}; every change is Super Admin
 * only (plan §18 J), because a setting changes pay for every company at once.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/settings")
@Tag(name = "Payroll Setup - Settings", description = "Platform-wide payroll settings (month days, legal limits, "
        + "deduction walls, cancellation windows, Bonus & EL payout, attendance and vacancy limits, GST). Every "
        + "setting follows the date: a change is scheduled from a future date with a reason, and readers use the value "
        + "in force on the date they work for. Rule problems come back as 422 `BUSINESS_RULE_VIOLATION` with one "
        + "`fieldErrors` entry per problem (`reason`, `effectiveFrom`, `value`, `value[2].percent` ...).")
public class AdminPayrollSettingController {

    private final PayrollSettingService settingService;

    public AdminPayrollSettingController(PayrollSettingService settingService) {
        this.settingService = settingService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "List Payroll Settings", description = """
            **Permission:** `payroll.setup_view`.

            Every setting in screen order (grouped by `group`) with its type, unit, limits or choices, what it is \
            used for, the value in force on `asOf` (default: today, IST) and the changes scheduled after it.""")
    public ApiResponse<List<PayrollSettingResponse>> list(
            @Parameter(description = "Show the values in force on this date (default today).")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ApiResponse.ok(settingService.list(asOf).stream().map(PayrollSettingResponse::from).toList());
    }

    @GetMapping("/{key}/history")
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "One setting's history", description = """
            **Permission:** `payroll.setup_view`.

            Every value the setting ever had or will have, newest date first, cancelled changes included \
            (`status: CANCELLED`), with who made each change, when and why.""")
    public ApiResponse<List<PayrollSettingRowResponse>> history(@PathVariable PayrollSettingKey key) {
        return ApiResponse.ok(settingService.history(key).stream().map(PayrollSettingRowResponse::from).toList());
    }

    @PostMapping("/preview")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Impact preview of a change", description = """
            **Super Admin only.** Saves nothing.

            Runs the same checks as Schedule except the reason (422 with the problem list if any fail), then \
            returns the value before and after and the preview in plain words. Month days, the cancellation \
            windows and the Piece Rate one-day wage add a worked example (e.g. salary ₹20,000, 31-day month, 2 \
            unpaid absences: ₹18,709.68 → ₹18,461.54 for Fixed 26).

            `impact` counts the running vacancies (published, ending on or after the change's date) the setting \
            reaches, by its scope (every vacancy, the Salary ones, the other types, the Piece Rate ones, or for \
            the night shift window those whose shift touches the old or the new window), their workers assigned \
            today and their companies (the top 10 by workers). `companiesNotified` says whether saving emails \
            those companies: false, with nothing counted, for a setting that only new Pay Structures, new \
            vacancies or internal checks use.""")
    public ApiResponse<PayrollSettingPreviewResponse> preview(@Valid @RequestBody ScheduleSettingChangeRequest request) {
        return ApiResponse.ok(PayrollSettingPreviewResponse.from(settingService.preview(toCommand(request))));
    }

    @PostMapping
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Schedule a change", description = """
            **Super Admin only.**

            The setting becomes `value` from `effectiveFrom`; until then the value in force stays. Rules: a reason; \
            a future date (from tomorrow, IST); Month days only from the 1st of a month; the value fits the \
            setting's type and limits (Month days Fixed N 20-31; cancellation windows: hours above 0 and going \
            down, % 0-100 and never going down, the first window without hours); one change per date (cancel the \
            scheduled one first); not the value already in force on that date; for the grace period, the minimum \
            ≤ default ≤ maximum on every date from the change on.

            Right after the save, the owner of each company with a running vacancy the setting reaches is \
            emailed (not for a setting whose preview says `companiesNotified: false`); \
            `GET /api/v1/admin/payroll/change-notices` shows who was told.""")
    public ApiResponse<PayrollSettingChangeResponse> schedule(@Valid @RequestBody ScheduleSettingChangeRequest request) {
        return ApiResponse.ok(PayrollSettingChangeResponse.from(settingService.schedule(toCommand(request))));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Cancel a future change", description = """
            **Super Admin only.**

            Only a change whose date is still ahead. It is kept with `status: CANCELLED` (history) and its date is \
            free again. A value already in force can't be cancelled: schedule a new change instead. Later changes \
            of the same setting come back in `warnings` to check. The companies that were emailed about the \
            change are told it is withdrawn.""")
    public ApiResponse<PayrollSettingChangeResponse> cancel(@PathVariable UUID id) {
        return ApiResponse.ok(PayrollSettingChangeResponse.from(settingService.cancel(id)));
    }

    private static ScheduleSettingChangeCommand toCommand(ScheduleSettingChangeRequest request) {
        return new ScheduleSettingChangeCommand(request.key(), request.value(), request.effectiveFrom(),
                request.reason());
    }
}
