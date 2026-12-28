package in.anytimework.atwbackend.attendance.api.admin;

import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceReportRowResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkRecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ManualAttendanceResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordUnitsCompletedRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceReportService;
import in.anytimework.atwbackend.attendance.application.AttendanceSearchCriteria;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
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
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Manual attendance entry (single + bulk), the "flag as forgotten check-out" action, Piece Rate units, one day's full
 * history, and the two attendance reports - this module's admin-side slice of the {@code attendance} resource next to
 * {@code AdminAttendanceController} (same base path {@code /admin/attendance}, different sub-paths - no routing
 * conflict). Deciding the requests these actions open is {@code AdminAttendanceApprovalQueueController}'s (payroll
 * redesign step 1h-2). This class performs no business logic beyond building/unwrapping
 * {@code ManualAttendanceService}/{@code AttendanceReportService}'s own types.
 */
@Tag(name = "Admin - Attendance (Manual Entry & Reports)", description = "Manual attendance entry, flagging a "
        + "forgotten check-out, Piece Rate units, and the daily/monthly attendance reports. Every endpoint requires the "
        + "matching attendance.* permission. The requests these actions open are decided in the approvals queue.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/attendance")
public class AdminAttendanceApprovalController {

    private final ManualAttendanceService manualAttendanceService;
    private final AttendanceReportService reportService;
    private final CurrentAdmin currentAdmin;

    public AdminAttendanceApprovalController(ManualAttendanceService manualAttendanceService, AttendanceReportService reportService,
                                             CurrentAdmin currentAdmin) {
        this.manualAttendanceService = manualAttendanceService;
        this.reportService = reportService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "Record manual attendance for one worker", description = """
            **Permission:** `attendance.manual_entry`.

            For a day that could not be punched online. `checkInAt` is required; `checkOutAt` may be \
            omitted while the shift's check-out is still taken (never on an ended assignment). Creates a new \
            row, or corrects the day's existing row (an absence, an unworked week-off not yet credited, an \
            earlier manual entry, or a rejected one entered again).

            **Refused, in this order:** `checkOutAt` before `checkInAt`, or a time in the future (400); an \
            unknown `vacancyApplicationId` (404); an assignment whose pay is settled (422; a day of it already \
            credited to payroll can still be changed with a correction request); an application never accepted, or an \
            assignment ended as a day-1 no-show (422); a date outside the assignment's working days (from day \
            1 - see Check in - to the vacancy's end date; none at all for a worker accepted after the \
            vacancy's last shift ended) or after it ended - payroll pays no such day (422); a day already \
            credited to payroll, whose attendance is locked (422 with code `DAY_CREDITED`; on a week-off date \
            with no attendance, or only a `WEEK_OFF` row, the message says it was credited as a paid day off; \
            overtime or week-off work still waiting can be decided; to change anything else, send a correction \
            request for the day: `POST /api/v1/admin/attendance/assignments/{assignmentId}/days/{date}/corrections`); \
            a check-in not before the moment the assignment ended - \
            payroll pays no such day (422); \
            a check-in before the worker was accepted, compared to the minute (422); a check-in outside that \
            shift's check-in window - from `EARLIEST_CHECK_IN_HOURS` before the start to the end (422); a \
            `checkOutAt` after the shift end and at or after the day's check-out closing time - \
            `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` after the shift end, or earlier when the next date's check-in \
            opens first (see Check out), the limit a punch has; the shift end itself is always allowed, also \
            on a day that closes at it, such as a 24-hour shift (422); a day with a face-verified check-in (flag a forgotten check-out instead) \
            or a forgotten check-out still waiting for its decision (422); a `checkOutAt` that changes a \
            face-verified check-out (422; leave it out to keep it - the same minute counts as unchanged); on \
            a day flagged as a forgotten check-out, a check-out later than its limit - the shift end, or the \
            moment the assignment ended when that came earlier (an extension clash keeps the shift end) - or \
            no check-out at all when the day has none on file (422); on an ended assignment, a `checkOutAt` \
            after the moment it ended - after an extension clash, after the later of the ending and that \
            day's shift end (422); a check-out on file that is before the new check-in (400: enter the \
            check-out too, or for a face-verified one an earlier check-in); no `checkOutAt` on an ended \
            assignment (it takes no more check-outs), while the worker is checked in on another day, or after \
            the day's check-out closed (422).

            **Decisions opened:** `MANUAL_ENTRY` (with the times); `OVERTIME` when the times record overtime \
            and the company's overtime mode is MANUAL; `WEEK_OFF_WORK` on a week-off day when that mode is \
            MANUAL. A DIFFERENT admin holding `attendance.approve` decides them, UNLESS no other active admin \
            holds it - then they are `SELF_APPROVED` by the recorder at once.

            **Payroll:** once nothing that holds the whole day waits for a decision (the `MANUAL_ENTRY`, decided \
            at once when self-approved, and on Piece Rate the units), payroll credits the day in the background \
            moments later; from then on its attendance is locked and the row's `credited` is true. A pending \
            `OVERTIME` or `WEEK_OFF_WORK` decision doesn't hold the day back: its extra credit follows when it is \
            approved. An entry on a day payroll had already passed as unpaid (an absence the worker did come \
            for, say) is credited the same way once decided.""")
    @PostMapping("/manual-entry")
    @PreAuthorize("@authz.has('attendance.manual_entry')")
    public ApiResponse<ManualAttendanceResponse> recordManualAttendance(@Valid @RequestBody RecordManualAttendanceRequest request) {
        var view = manualAttendanceService.recordManualAttendance(request.vacancyApplicationId(), request.attendanceDate(),
                request.checkInAt(), request.checkOutAt(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(ManualAttendanceResponse.from(view));
    }

    @Operation(summary = "Record manual attendance for several workers at once", description = """
            **Permission:** `attendance.manual_entry`.

            The bulk sibling of the single manual-entry endpoint - one shared date/check-in/check-out \
            applied across several `vacancyApplicationIds` in one action (each resulting row is stamped \
            `isBulkEntry = true`), at most 200; a repeated id is entered once. Same rules as the single entry, \
            item by item: partial success \
            is the expected outcome, not an all-or-nothing failure - see the response's own `failures` list. \
            An assignment whose pay is settled, or a day already credited to payroll, fails only its own \
            item, with the same message as the single entry.""")
    @PostMapping("/manual-entry/bulk")
    @PreAuthorize("@authz.has('attendance.manual_entry')")
    public ApiResponse<BulkActionResult> recordManualAttendanceBulk(@Valid @RequestBody BulkRecordManualAttendanceRequest request) {
        BulkActionResult result = manualAttendanceService.recordManualAttendanceBulk(request.vacancyApplicationIds(),
                request.attendanceDate(), request.checkInAt(), request.checkOutAt(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(result);
    }

    @Operation(summary = "Flag an attendance row as a forgotten check-out", description = """
            **Permission:** `attendance.mark_forgotten_checkout`.

            For a day checked in but never checked out, once its shift has ended - or at any time once the \
            assignment has ended (the worker can't check out any more). Pre-fills the check-out with the \
            vacancy's SCHEDULED shift end, or with the moment the assignment ended when that came earlier \
            (an extension clash keeps the shift end) - never an observed time, there is none. Records no \
            overtime, and opens a `FORGOTTEN_CHECKOUT` decision for an approver, who may move the time \
            earlier. Refused (422) for a day with no check-in, a day already checked out, a day already \
            flagged, or a shift that hasn't ended yet on an assignment still running. (The system flags a \
            day the same way when the worker tries to check out after the day's check-out closed or after \
            the assignment ended, or checks in for a later shift, and when the assignment ends.)

            **Known limitation:** the governing spec requires the company OWNER specifically to approve a \
            forgotten check-out; this codebase has no company-portal auth/owner concept yet, so any \
            `attendance.approve` holder may approve it for now - see this endpoint's own module documentation.""")
    @Parameter(name = "attendanceId", description = "Attendance row id.")
    @PostMapping("/{attendanceId}/forgotten-checkout")
    @PreAuthorize("@authz.has('attendance.mark_forgotten_checkout')")
    public ApiResponse<ManualAttendanceResponse> markForgottenCheckout(@PathVariable UUID attendanceId) {
        return ApiResponse.ok(ManualAttendanceResponse.from(
                manualAttendanceService.markForgottenCheckout(attendanceId, currentAdmin.id().orElse(null))));
    }

    @Operation(summary = "One attendance day's full history", description = """
            **Permission:** `attendance.view`.

            The day's row with its current decisions, who entered it by hand (`recordedBy`), every decision \
            ever made about it (`approvalHistory`, oldest first - replaced and cancelled ones included, with \
            `supersededAt`) and every edit (`adjustments`, e.g. an approver moving a forgotten check-out's \
            time). The approvals queue's "open the day" view. `row.credited` says whether payroll has already \
            credited the day (its attendance is then locked). 404 for an unknown id.""")
    @Parameter(name = "attendanceId", description = "Attendance row id.")
    @GetMapping("/{attendanceId}/history")
    @PreAuthorize("@authz.has('attendance.view')")
    public ApiResponse<ManualAttendanceResponse> history(@PathVariable UUID attendanceId) {
        return ApiResponse.ok(ManualAttendanceResponse.from(manualAttendanceService.getDetail(attendanceId)));
    }

    @Operation(summary = "Record a PIECE_RATE day's completed-units count", description = """
            **Permission:** `attendance.manual_entry`.

            For a PIECE_RATE assignment's PRESENT day; recording again replaces the earlier figure. Opens a \
            `UNITS` decision: a DIFFERENT admin approves the count (or fewer) or rejects it (0 units paid), \
            UNLESS no other active admin holds `attendance.approve` - then it is self-approved by the \
            recorder at once. `unitsCompleted` takes at most 8 digits before the decimal point and 2 after \
            it, a trailing zero counting as a decimal (`12.340` is refused; send `12.34`) - else 400. 404 for \
            an unknown id. Refused (422), in this order: a non-PRESENT day; a non-PIECE_RATE assignment; an \
            assignment whose pay is settled; a day already credited to payroll (code `DAY_CREDITED`: its \
            units were credited with the day; to change the count, send a correction request for the day). \
            Once the units are decided (at once when self-approved), payroll credits the day in the \
            background moments later.""")
    @Parameter(name = "attendanceId", description = "Attendance row id.")
    @PostMapping("/{attendanceId}/units")
    @PreAuthorize("@authz.has('attendance.manual_entry')")
    public ApiResponse<ManualAttendanceResponse> recordUnitsCompleted(@PathVariable UUID attendanceId,
            @Valid @RequestBody RecordUnitsCompletedRequest request) {
        var view = manualAttendanceService.recordUnitsCompleted(attendanceId, request.unitsCompleted(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(ManualAttendanceResponse.from(view));
    }

    @Operation(summary = "Daily attendance listing", description = """
            **Permission:** `attendance.view`.

            Every attendance row for one calendar date, optionally narrowed to one assignment, one vacancy \
            posting, or one company (the most specific id given wins: `vacancyApplicationId` > `vacancyId` \
            > `companyId`). Plain paginated query, no aggregation/export. Each row carries the day's current \
            decisions (`approvals`); to find what waits for a decision use the approvals queue. `credited` \
            says whether payroll has already credited the day: its attendance is then locked.""")
    @Parameter(name = "attendanceDate", description = "Required. The calendar date to report on.")
    @Parameter(name = "vacancyApplicationId", description = "Narrow to one assignment.")
    @Parameter(name = "vacancyId", description = "Narrow to one vacancy posting (every worker ever assigned to it). Ignored if vacancyApplicationId is given.")
    @Parameter(name = "companyId", description = "Narrow to one company (every vacancy it owns). Ignored if vacancyApplicationId or vacancyId is given.")
    @GetMapping("/reports/daily")
    @PreAuthorize("@authz.has('attendance.view')")
    public ApiResponse<PageResponse<AttendanceReportRowResponse>> dailyReport(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate attendanceDate,
            @RequestParam(required = false) UUID vacancyApplicationId,
            @RequestParam(required = false) UUID vacancyId,
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) AttendanceStatus status,
            Pageable pageable) {
        AttendanceSearchCriteria criteria = new AttendanceSearchCriteria(attendanceDate, vacancyApplicationId, vacancyId,
                companyId, status);
        return ApiResponse.ok(mapPage(reportService.dailyReport(criteria, pageable), AttendanceReportRowResponse::from));
    }

    @Operation(summary = "Monthly attendance register grid", description = """
            **Permission:** `attendance.view`.

            One worker's or one assignment's attendance across a calendar month, oldest first - exactly \
            one of `vacancyApplicationId`/`workerId` must be given. Not paginated (bounded by a calendar \
            month's own day count). `credited` says whether payroll has already credited the day: its \
            attendance is then locked.""")
    @Parameter(name = "vacancyApplicationId", description = "One specific assignment's register. Exactly one of this or workerId is required.")
    @Parameter(name = "workerId", description = "One worker's register across every assignment they held that month. Exactly one of this or vacancyApplicationId is required.")
    @Parameter(name = "month", description = "Calendar month, e.g. 2026-12.")
    @GetMapping("/reports/monthly")
    @PreAuthorize("@authz.has('attendance.view')")
    public ApiResponse<List<AttendanceReportRowResponse>> monthlyRegister(
            @RequestParam(required = false) UUID vacancyApplicationId,
            @RequestParam(required = false) UUID workerId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(reportService.monthlyRegister(vacancyApplicationId, workerId, month).stream()
                .map(AttendanceReportRowResponse::from).toList());
    }

    /** No {@code PageResponse.map(...)} exists on purpose (it is a plain transport record, not a functor) - mirrors {@code AdminVacancyApplicationController}'s identical helper. */
    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
