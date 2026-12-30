package in.anytimework.atwbackend.vacancy.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCancellationConfirmRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCancellationPreviewRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCancellationQuoteResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCancellationResultResponse;
import in.anytimework.atwbackend.vacancy.application.ConfirmCancellationCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyCancellationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Cancel or shorten a published vacancy for the company (payroll redesign step 2h) - thin unwrapping of
 * {@link VacancyCancellationService}. The company has no portal yet, so an admin does it at the company's request.
 */
@Tag(name = "Admin - Vacancy Cancellation", description = "Cancel or shorten a published vacancy at the company's "
        + "request (step 2h): preview the Cancellation Compensation, then confirm with who asked. Only the first "
        + "removed working day is charged, at the window's % for the hours left before its shift.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/vacancies")
public class AdminVacancyCancellationController {

    private final VacancyCancellationService service;

    public AdminVacancyCancellationController(VacancyCancellationService service) {
        this.service = service;
    }

    @Operation(summary = "Preview a cancel or shorten", description = """
            **Permission:** `vacancy.cancel`. Saves nothing.

            What the change would do and what the company would owe now:

            - **Which days go.** A day whose check-in has opened ("Earliest check-in" hours before the shift) is \\
              kept: its workers finish it and are paid normal wages. `CANCEL` keeps every started day and ends the \\
              vacancy after the last one (`lastKeptDay`; null when it hasn't started, and then every booking ends \\
              now); the vacancy becomes `CANCELLED` at once, so nobody new joins. `SHORTEN` moves the end date to \\
              `newEndDate`, never before the last started day.
            - **The charge.** Only `firstRemovedDay` (the first removed working day, week-offs skipped) is \\
              charged: each worker booked that day gets `oneDayWage` × `windowPercent` (the Cancellation windows \\
              for `hoursBefore`), to the paisa. A worker on approved leave that day, or whose booking already ended, \\
              is not charged for. One-day wage: Daily = the day rate; Hourly = the rate × the shift's paid hours; \\
              Salary = the salary ÷ the days in that month; Piece Rate = the Payroll Settings value.
            - `notes` explains the figures in plain lines; show them as they are. Keep `fingerprint` for the \\
              confirm.

            **422** for a vacancy that isn't published (a draft, or already cancelled), a `newEndDate` on a \\
            cancel, a missing or impossible `newEndDate` on a shorten (not before the current end date, before \\
            the first day, or before the last started day), nothing left to cancel, or a missing Payroll Setting. \\
            **404** when the vacancy doesn't exist.""")
    @Parameter(name = "vacancyId", description = "Vacancy id.")
    @PostMapping("/{vacancyId}/cancellation/preview")
    @PreAuthorize("@authz.has('vacancy.cancel')")
    public ApiResponse<VacancyCancellationQuoteResponse> preview(@PathVariable UUID vacancyId,
            @Valid @RequestBody VacancyCancellationPreviewRequest request) {
        return ApiResponse.ok(VacancyCancellationQuoteResponse.from(service.preview(vacancyId, request.action(),
                request.newEndDate())));
    }

    @Operation(summary = "Confirm a cancel or shorten", description = """
            **Permission:** `vacancy.cancel`.

            Makes the previewed change and records the Cancellation Compensation, in one step. Send the same \\
            `action` and `newEndDate` as the preview, its `fingerprint`, who at the company asked \\
            (`requestedBy`, required) and a new `requestId` (UUID) made by the screen.

            The charge is worked out again now: **409** when it differs from the preview (a window's time passed, \\
            a worker joined or left, a setting changed): preview again and show the new figures. The same \\
            `requestId` again (a double click, a retry) answers the first confirm with `alreadyConfirmed` = \\
            true and changes nothing; a `requestId` already used on another vacancy is a **409**.

            The record (`compensationId`) is `AWAITING_PAYMENT` when there is something to pay (the company is \\
            billed it on its own invoice line, and its workers are paid once it pays: both come later) or \\
            `NO_CHARGE`. The amount never changes after the confirm; a Super Admin can void a mistake. Workers \\
            get no message. The vacancy's open refill signal is closed, and Earned Leave drawn in advance for a \\
            removed day goes back to the worker's balance.

            Also **422** and **404** as for the preview.""")
    @Parameter(name = "vacancyId", description = "Vacancy id.")
    @PostMapping("/{vacancyId}/cancellation")
    @PreAuthorize("@authz.has('vacancy.cancel')")
    public ApiResponse<VacancyCancellationResultResponse> confirm(@PathVariable UUID vacancyId,
            @Valid @RequestBody VacancyCancellationConfirmRequest request) {
        return ApiResponse.ok(VacancyCancellationResultResponse.from(service.confirm(vacancyId,
                new ConfirmCancellationCommand(request.action(), request.newEndDate(), request.fingerprint(),
                        request.requestedBy(), request.requestId()))));
    }
}
