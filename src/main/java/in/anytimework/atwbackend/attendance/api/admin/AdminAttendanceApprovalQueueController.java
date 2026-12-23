package in.anytimework.atwbackend.attendance.api.admin;

import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalQueueItemResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalSummaryResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RejectAttendanceRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalQueueItem;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalSearchCriteria;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The attendance approvals queue (payroll redesign step 1h-2): every decision an attendance day waits for - a manual
 * entry, a forgotten check-out, a late arrival or normal day in Manual mode, overtime, week-off work, Piece Rate units -
 * listed, counted, approved and rejected in one place. Thin: everything is {@code AttendanceApprovalService}'s.
 */
@Tag(name = "Admin - Attendance Approvals", description = "The queue of attendance decisions waiting for a person, "
        + "their counts, and approve/reject (one at a time or several at once).")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/attendance/approvals")
public class AdminAttendanceApprovalQueueController {

    private final AttendanceApprovalService approvalService;
    private final CurrentAdmin currentAdmin;

    public AdminAttendanceApprovalQueueController(AttendanceApprovalService approvalService, CurrentAdmin currentAdmin) {
        this.approvalService = approvalService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "List attendance requests (the approvals queue)", description = """
            **Permission:** `attendance.view`.

            Decisions with the day they are about. Pending ones by default (`status`), oldest request first \
            unless `sort` says otherwise (sortable: `requestedAt`, `decidedAt`, `subject`, `status`). \
            `overdue=true` keeps pending requests waiting 24 hours or more. Narrow with the most specific \
            of `vacancyApplicationId` > `vacancyId` > `companyId`, and with the attendance dates \
            `from`/`to`.""")
    @Parameter(name = "status", description = "Default PENDING.")
    @Parameter(name = "subject", description = "MANUAL_ENTRY, FORGOTTEN_CHECKOUT, LATE_ARRIVAL, NORMAL_DAY, OVERTIME, "
            + "WEEK_OFF_WORK or UNITS.")
    @Parameter(name = "from", description = "Earliest attendance date (inclusive).")
    @Parameter(name = "to", description = "Latest attendance date (inclusive).")
    @Parameter(name = "overdue", description = "true: only pending requests waiting 24 hours or more.")
    @GetMapping
    @PreAuthorize("@authz.has('attendance.view')")
    public ApiResponse<PageResponse<AttendanceApprovalQueueItemResponse>> list(
            @RequestParam(required = false) ApprovalStatus status,
            @RequestParam(required = false) ApprovalSubject subject,
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) UUID vacancyId,
            @RequestParam(required = false) UUID vacancyApplicationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Boolean overdue,
            Pageable pageable) {
        AttendanceApprovalSearchCriteria criteria = new AttendanceApprovalSearchCriteria(status, subject, companyId,
                vacancyId, vacancyApplicationId, from, to, overdue);
        PageResponse<AttendanceApprovalQueueItem> page = approvalService.list(criteria, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(AttendanceApprovalQueueItemResponse::from)
                .toList(), page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "Count waiting attendance requests", description = """
            **Permission:** `attendance.view`.

            How many requests wait for a decision and how many are overdue (24 hours or more), in total \
            and per subject - for the dashboard badge and the queue's tabs. Narrowed like the list.""")
    @GetMapping("/summary")
    @PreAuthorize("@authz.has('attendance.view')")
    public ApiResponse<AttendanceApprovalSummaryResponse> summary(
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) UUID vacancyId,
            @RequestParam(required = false) UUID vacancyApplicationId) {
        return ApiResponse.ok(AttendanceApprovalSummaryResponse.from(
                approvalService.summary(companyId, vacancyId, vacancyApplicationId)));
    }

    @Operation(summary = "Approve an attendance request", description = """
            **Permission:** `attendance.approve`.

            The body is optional - leave it out to approve the request as it stands. `approvedMinutes` \
            (OVERTIME: 1 to the minutes recorded), `approvedUnits` (UNITS: 0 to the units recorded) and \
            `checkOutAt` (FORGOTTEN_CHECKOUT: between the check-in and the time the flag filled in, else 422; \
            the change is logged) each apply to their subject only (400 otherwise). The time the flag filled \
            in is the shift end, or the moment the assignment ended when that came earlier (an extension \
            clash keeps the shift end).

            **Refused (422), in this order:** a request no longer pending (already decided, self-approved or \
            replaced); on a day already credited to payroll, any request other than OVERTIME or \
            WEEK_OFF_WORK (code `DAY_CREDITED`: the day's attendance is locked - only its overtime, for fewer \
            minutes too, and its week-off work can still be decided; any other change needs a payroll \
            correction, which isn't available yet); your own request - a manual entry, units, or the \
            overtime/week-off decision your manual entry opened needs a DIFFERENT admin (whoever flagged a \
            forgotten check-out may approve it).

            **Payroll:** once nothing that holds the whole day waits for a decision (a manual entry, a forgotten \
            check-out, a late arrival, a normal day, and on Piece Rate the units), payroll credits the day in the \
            background moments later; from then on its attendance is locked. A pending `OVERTIME` or \
            `WEEK_OFF_WORK` decision doesn't hold the day back: approving it adds its extra credit.""")
    @Parameter(name = "approvalId", description = "The decision id (approval.id in the queue).")
    @PostMapping("/{approvalId}/approve")
    @PreAuthorize("@authz.has('attendance.approve')")
    public ApiResponse<AttendanceApprovalQueueItemResponse> approve(@PathVariable UUID approvalId,
            @Valid @RequestBody(required = false) ApproveAttendanceRequest request) {
        ApproveAttendanceRequest body = request != null ? request : new ApproveAttendanceRequest(null, null, null);
        return ApiResponse.ok(AttendanceApprovalQueueItemResponse.from(approvalService.approve(approvalId,
                currentAdmin.id().orElse(null), body.approvedMinutes(), body.approvedUnits(), body.checkOutAt())));
    }

    @Operation(summary = "Reject an attendance request", description = """
            **Permission:** `attendance.approve`.

            Always with a `reason` (1-500 characters once spaces at either end are removed). What it does \
            depends on the subject: MANUAL_ENTRY - \
            the day becomes an absence (excused when leave covers it) - or, on one of the assignment's \
            week-off days, an unworked `WEEK_OFF` (no absence, nothing toward the auto-exit run of absences, \
            and a Salary assignment is paid the day off by the payroll sweep, like a week-off with no \
            attendance) - and its times, overtime and units are \
            cleared (an admin may enter a corrected entry); LATE_ARRIVAL / NORMAL_DAY - the day stays paid \
            for the time worked, flagged; OVERTIME - no overtime paid; WEEK_OFF_WORK - the hours are paid \
            without the week-off extra; UNITS - 0 units paid. A FORGOTTEN_CHECKOUT can't be rejected \
            (approve it, moving the check-out earlier), and neither can a MANUAL_ENTRY whose day has a \
            face-verified check-out (the worker was there: enter the day again without a check-out to correct \
            its check-in). Refused (422) like approve, `DAY_CREDITED` included: on a day already credited to \
            payroll only OVERTIME and WEEK_OFF_WORK can be rejected.""")
    @Parameter(name = "approvalId", description = "The decision id (approval.id in the queue).")
    @PostMapping("/{approvalId}/reject")
    @PreAuthorize("@authz.has('attendance.approve')")
    public ApiResponse<AttendanceApprovalQueueItemResponse> reject(@PathVariable UUID approvalId,
            @Valid @RequestBody RejectAttendanceRequest request) {
        return ApiResponse.ok(AttendanceApprovalQueueItemResponse.from(
                approvalService.reject(approvalId, currentAdmin.id().orElse(null), request.reason())));
    }

    @Operation(summary = "Approve several attendance requests at once", description = """
            **Permission:** `attendance.approve`.

            Up to 200 requests, each approved as it stands (overtime and units in full, a forgotten \
            check-out at the time the flag filled in - see Approve) in its own transaction: partial success \
            is expected - see the response's `failures` list (for example your own requests, ones already \
            decided, or a request other than overtime or week-off work on a day already credited to payroll, \
            each with the message Approve gives).""")
    @PostMapping("/bulk-approve")
    @PreAuthorize("@authz.has('attendance.approve')")
    public ApiResponse<BulkActionResult> bulkApprove(@Valid @RequestBody BulkApproveAttendanceRequest request) {
        return ApiResponse.ok(approvalService.bulkApprove(request.approvalIds(), currentAdmin.id().orElse(null)));
    }
}
