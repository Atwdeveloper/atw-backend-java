package in.anytimework.atwbackend.attendance.correction.api.admin;

import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalQueueItemResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.AttendanceCorrectionPreviewResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.PreviewAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.SubmitAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalQueueController;

/**
 * Correction requests for days already credited to payroll (payroll redesign step 2a-2, plan §18 AS-44): the maker
 * previews and submits by assignment and date (a date reaches a credited Salary week-off that has no attendance row),
 * and the checker gets a fresh preview of a pending request before approving it in the approvals queue
 * ({@code AdminAttendanceApprovalQueueController}, which also rejects it). Thin: everything is
 * {@code AttendanceCorrectionService}'s.
 */
@Tag(name = "Admin - Attendance Corrections", description = "Corrections of days already credited to payroll: "
        + "preview and submit a correction request (maker), and a fresh preview of a pending one (checker). Approving "
        + "and rejecting happen in the approvals queue.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/attendance")
public class AdminAttendanceCorrectionController {

    private final AttendanceCorrectionService correctionService;
    private final CurrentAdmin currentAdmin;

    public AdminAttendanceCorrectionController(AttendanceCorrectionService correctionService, CurrentAdmin currentAdmin) {
        this.correctionService = correctionService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "Preview a correction of a day already credited to payroll", description = """
            **Permission:** `attendance.manual_entry`.

            What correcting the day would do, before submitting it: the day now (`prior`) and once corrected \
            (`corrected`, with its status worked out), the pay difference payroll would post as correction \
            credits (`corrections`, `grossChange`, `netChange`, the months they are paid in), credit types the \
            day would newly need (`newCreditTypes`: normal crediting makes them after the approval), credits \
            left as they are (`notCorrected`), whether submitting approves it at once (`selfApproval`), and the \
            `fingerprint` to submit it with. Writes nothing.

            A correction may change a worked day's `checkInAt` and `checkOutAt` (both required), a Piece Rate \
            day's `unitsCompleted` (left out: the approved units are kept) and, in Manual overtime mode, its \
            `overtimeMinutes` (the approved minutes; left out means 0); or mark it `absent`: an absence \
            (excused when leave covers the day), or an unworked week-off on a week-off date. A face-verified \
            punch never changes: send it as the app shows it (to the minute) to keep it.

            **Refused (400), before anything is looked up:** a blank reason or one over 500 characters, negative \
            units or minutes, more than 2 decimals of units. **Refused (404):** an unknown assignment.

            **Refused, in this order (422 unless marked 400):** an application never accepted, or a date outside the \
            assignment's working days or after it ended (the manual entry's texts); a day with no credit \
            ("... has no credit for this assignment, so there is nothing to correct: enter the day normally."); \
            a paid leave day (the leave flow owns it); the facts' shape - absent with a time, units or minutes; \
            a worked day without both times; a check-out not after the check-in; units on a vacancy that isn't \
            Piece Rate; minutes in Auto overtime mode; a Piece Rate day with no approved units to keep and none \
            sent; a first entry's checks (the manual entry's texts): a time still to come (400, "Attendance \
            can't be recorded for a time still to come."), a check-in not before the ending or before \
            the acceptance, outside the shift's check-in window, a check-out after the day stopped taking \
            check-outs or after the ending, and on a day that was a forgotten check-out a check-out after its \
            limit; a face-verified check-in or check-out changed, or a day with one marked absent; Manual mode \
            overtime minutes on a vacancy that doesn't pay overtime, more than the time from the shift end to \
            the check-out, or below the "starts after" minimum; another request of the day waiting for a \
            decision (decide it first); the day's current facts (nothing to correct); payroll's own refusals \
            (for example pay terms changed after the day was paid).""")
    @Parameter(name = "assignmentId", description = "The assignment (vacancy application) id.")
    @Parameter(name = "date", description = "The attendance date, yyyy-MM-dd.", example = "2026-12-01")
    @PostMapping("/assignments/{assignmentId}/days/{date}/corrections/preview")
    @PreAuthorize("@authz.has('attendance.manual_entry')")
    public ApiResponse<AttendanceCorrectionPreviewResponse> preview(@PathVariable UUID assignmentId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody PreviewAttendanceCorrectionRequest request) {
        return ApiResponse.ok(AttendanceCorrectionPreviewResponse.from(correctionService.preview(assignmentId, date,
                request.toCommand(), currentAdmin.id().orElse(null))));
    }

    @Operation(summary = "Submit a correction request for a day already credited to payroll", description = """
            **Permission:** `attendance.manual_entry`.

            The same facts as the preview, with the `fingerprint` of the preview you reviewed. The preview is \
            worked out again: when the amounts changed since (the month was released, or another change reached \
            the day), it is refused with 409 and nothing is written - "The amounts changed since they were \
            reviewed (the month was released, or another change reached this day). Review the correction \
            again." A credited week-off of a Salary vacancy with no attendance row first gets the unworked \
            `WEEK_OFF` row its paid day off stands for (it stays if the request is rejected). The request \
            replaces any pending correction of the day.

            **Approval:** a DIFFERENT admin holding `attendance.approve` approves it in the approvals queue, \
            with the fingerprint of their own fresh preview \
            (`GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview`). It is `SELF_APPROVED` at \
            once only when no other active admin holds `attendance.approve`, the gross change is at most \
            ₹5,000.00 either way (and so is the day's self-approved change in all, this one added to the \
            corrections of the day self-approved before), and nothing new becomes payable (`newCreditTypes` \
            empty): the facts are \
            written and payroll posts the correction credits in this same call (the answer carries \
            `correction.posted`). Otherwise it waits; while it waits, the day stays paid as it was.

            **Refused:** as the preview (400, 404, 422, same order), plus a missing or malformed \
            `fingerprint` (400) and the 409 above.

            Answers the request as the approvals queue shows it.""")
    @Parameter(name = "assignmentId", description = "The assignment (vacancy application) id.")
    @Parameter(name = "date", description = "The attendance date, yyyy-MM-dd.", example = "2026-12-01")
    @PostMapping("/assignments/{assignmentId}/days/{date}/corrections")
    @PreAuthorize("@authz.has('attendance.manual_entry')")
    public ApiResponse<AttendanceApprovalQueueItemResponse> submit(@PathVariable UUID assignmentId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody SubmitAttendanceCorrectionRequest request) {
        return ApiResponse.ok(AttendanceApprovalQueueItemResponse.from(correctionService.submit(assignmentId, date,
                request.toCommand(), request.fingerprint(), currentAdmin.id().orElse(null))));
    }

    @Operation(summary = "Preview a pending correction request (for its approver)", description = """
            **Permission:** `attendance.approve`.

            A fresh preview of the request's facts against the day as it stands now, in the same shape as the \
            maker's preview: review it, then approve the request in the approvals queue with this preview's \
            `fingerprint` (`POST /api/v1/admin/attendance/approvals/{approvalId}/approve`). `selfApproval` is \
            false: you approve it. Writes nothing.

            **Refused (404):** no such request.

            **Refused (422), in this order:** a request that isn't a correction ("Only a correction request has \
            a correction preview."); one no longer pending ("This correction is no longer waiting for a \
            decision."); a day that changed since the submit so the request no longer applies - a face-verified \
            punch it would change, another request of the day waiting, overtime minutes outside the limits; \
            payroll's own refusals.""")
    @Parameter(name = "approvalId", description = "The correction request's id (approval.id in the queue).")
    @GetMapping("/approvals/{approvalId}/correction-preview")
    @PreAuthorize("@authz.has('attendance.approve')")
    public ApiResponse<AttendanceCorrectionPreviewResponse> previewForChecker(@PathVariable UUID approvalId) {
        return ApiResponse.ok(AttendanceCorrectionPreviewResponse.from(
                correctionService.previewForChecker(approvalId, currentAdmin.id().orElse(null))));
    }
}
