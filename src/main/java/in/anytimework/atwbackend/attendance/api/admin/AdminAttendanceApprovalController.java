package in.anytimework.atwbackend.attendance.api.admin;

import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceReportRowResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkRecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ManualAttendanceResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordUnitsCompletedRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceReportService;
import in.anytimework.atwbackend.attendance.application.AttendanceSearchCriteria;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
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
 * Manual attendance entry (single + bulk), the forgotten-check-out flow, admin approval, and the two
 * attendance reports - this module's OWN admin-side slice of the {@code attendance} resource, distinct
 * from the concurrently-built online-punch/daily-fact engine's own {@code AdminAttendanceController} (same
 * base path {@code /admin/attendance}, different sub-paths - no routing conflict, mirrors {@code
 * vacancy.api.admin.AdminVacancyApplicationController}'s identical split from {@code AdminVacancyController}).
 * Named {@code AdminAttendanceApprovalController} (not plain {@code AdminAttendanceController}, already
 * taken by that other controller) per this task's own suggested name for exactly this situation. This
 * class performs no business logic beyond building/unwrapping {@code ManualAttendanceService}/{@code
 * AttendanceReportService}'s own types.
 */
@Tag(name = "Admin - Attendance (Manual Entry & Reports)", description = "Manual attendance entry, the "
        + "forgotten-check-out flow, admin approval, and the daily/monthly attendance reports. Every "
        + "endpoint requires the matching attendance.* permission.")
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
            omitted if the shift is still ongoing. Creates a new row, or corrects an existing one for the \
            same assignment/date (`entryMethod` is always re-stamped `MANUAL`).

            The resulting row needs approval by a DIFFERENT admin UNLESS no other admin holding \
            `attendance.approve` exists, in which case it is immediately `SELF_APPROVED` by the recorder.""")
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
            `isBulkEntry = true`). Partial success is the expected outcome, not an all-or-nothing failure - \
            see the response's own `failures` list.""")
    @PostMapping("/manual-entry/bulk")
    @PreAuthorize("@authz.has('attendance.manual_entry')")
    public ApiResponse<BulkActionResult> recordManualAttendanceBulk(@Valid @RequestBody BulkRecordManualAttendanceRequest request) {
        BulkActionResult result = manualAttendanceService.recordManualAttendanceBulk(request.vacancyApplicationIds(),
                request.attendanceDate(), request.checkInAt(), request.checkOutAt(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(result);
    }

    @Operation(summary = "Flag an attendance row as a forgotten check-out", description = """
            **Permission:** `attendance.mark_forgotten_checkout`.

            Pre-fills the check-out time with the vacancy's own SCHEDULED shift-end (never an observed \
            time - there is none) and requires approval. Rejected (422) if there is no check-in recorded at \
            all, or if the row already carries a real (non-prefilled) check-out time.

            **Known limitation:** the governing spec requires the company OWNER specifically to approve a \
            forgotten check-out; this codebase has no company-portal auth/owner concept yet, so any \
            `attendance.approve` holder may approve it for now - see this endpoint's own module documentation.""")
    @Parameter(name = "attendanceId", description = "Attendance row id.")
    @PostMapping("/{attendanceId}/forgotten-checkout")
    @PreAuthorize("@authz.has('attendance.mark_forgotten_checkout')")
    public ApiResponse<ManualAttendanceResponse> markForgottenCheckout(@PathVariable UUID attendanceId) {
        return ApiResponse.ok(ManualAttendanceResponse.from(manualAttendanceService.markForgottenCheckout(attendanceId)));
    }

    @Operation(summary = "Approve a pending manual-entry or forgotten-checkout row", description = """
            **Permission:** `attendance.approve`.

            Rejected (422) if the row is not currently `PENDING_APPROVAL` (including an already \
            `SELF_APPROVED` row - it needs no second approval at all), or if the approving admin is the \
            SAME admin who recorded the entry.

            `editedCheckOutAt` is optional. For a `FORGOTTEN_CHECKOUT` row specifically, it may only move \
            the time DOWN toward the actual departure time if known - never later than the vacancy's \
            scheduled shift-end (rejected 422 otherwise). An ordinary `MANUAL_ENTRY` row carries no such \
            ceiling. Every edit is logged (old value, new value, who, when).""")
    @Parameter(name = "attendanceId", description = "Attendance row id.")
    @PostMapping("/{attendanceId}/approve")
    @PreAuthorize("@authz.has('attendance.approve')")
    public ApiResponse<ManualAttendanceResponse> approveAttendance(@PathVariable UUID attendanceId,
            @RequestBody ApproveAttendanceRequest request) {
        var view = manualAttendanceService.approveAttendance(attendanceId, currentAdmin.id().orElse(null), request.editedCheckOutAt());
        return ApiResponse.ok(ManualAttendanceResponse.from(view));
    }

    @Operation(summary = "Record a PIECE_RATE day's completed-units count", description = """
            **Permission:** `attendance.manual_entry`.

            For a PIECE_RATE assignment's PRESENT day. Needs approval by a DIFFERENT admin UNLESS no other \
            admin holding `attendance.approve` exists, in which case it is immediately self-approved by the \
            recorder - the identical maker-checker rule the day's own manual entry already follows, applied \
            to this SEPARATE units-approval track. Rejected (422) for a non-PIECE_RATE assignment or a \
            non-PRESENT day.""")
    @Parameter(name = "attendanceId", description = "Attendance row id.")
    @PostMapping("/{attendanceId}/units")
    @PreAuthorize("@authz.has('attendance.manual_entry')")
    public ApiResponse<ManualAttendanceResponse> recordUnitsCompleted(@PathVariable UUID attendanceId,
            @Valid @RequestBody RecordUnitsCompletedRequest request) {
        var view = manualAttendanceService.recordUnitsCompleted(attendanceId, request.unitsCompleted(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(ManualAttendanceResponse.from(view));
    }

    @Operation(summary = "Approve a pending units-completed figure", description = """
            **Permission:** `attendance.approve`.

            Rejected (422) if the row's units are not currently `PENDING_APPROVAL` (including an already \
            `SELF_APPROVED` figure - it needs no second approval at all), or if the approving admin is the \
            SAME admin who recorded the units.""")
    @Parameter(name = "attendanceId", description = "Attendance row id.")
    @PostMapping("/{attendanceId}/units/approve")
    @PreAuthorize("@authz.has('attendance.approve')")
    public ApiResponse<ManualAttendanceResponse> approveUnits(@PathVariable UUID attendanceId) {
        var view = manualAttendanceService.approveUnits(attendanceId, currentAdmin.id().orElse(null));
        return ApiResponse.ok(ManualAttendanceResponse.from(view));
    }

    @Operation(summary = "Daily attendance listing", description = """
            **Permission:** `attendance.view`.

            Every attendance row for one calendar date, optionally narrowed to one assignment, one vacancy \
            posting, or one company (the most specific id given wins: `vacancyApplicationId` > `vacancyId` \
            > `companyId`). Plain paginated query, no aggregation/export.""")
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
            @RequestParam(required = false) ApprovalStatus approvalStatus,
            Pageable pageable) {
        AttendanceSearchCriteria criteria = new AttendanceSearchCriteria(attendanceDate, vacancyApplicationId, vacancyId,
                companyId, status, approvalStatus);
        return ApiResponse.ok(mapPage(reportService.dailyReport(criteria, pageable), AttendanceReportRowResponse::from));
    }

    @Operation(summary = "Monthly attendance register grid", description = """
            **Permission:** `attendance.view`.

            One worker's or one assignment's attendance across a calendar month, oldest first - exactly \
            one of `vacancyApplicationId`/`workerId` must be given. Not paginated (bounded by a calendar \
            month's own day count).""")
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
