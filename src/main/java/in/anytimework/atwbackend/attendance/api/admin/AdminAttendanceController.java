package in.anytimework.atwbackend.attendance.api.admin;

import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceSettingResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.UpdateAttendanceSettingRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.AttendanceSettingService;
import in.anytimework.atwbackend.attendance.application.AttendanceSettingView;
import in.anytimework.atwbackend.attendance.application.AttendanceFactView;
import in.anytimework.atwbackend.attendance.application.UpdateAttendanceSettingCommand;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

/**
 * Online check-in/check-out and the company-level attendance-setting read/update - the CORE of the
 * attendance module (manual attendance entry, forgotten-checkout approval, leave, and reports are a
 * separate, concurrently-built capability in this same module - see
 * {@code in.anytimework.atwbackend.attendance.domain.Attendance}'s own class Javadoc). Gated by the new
 * {@code attendance.record} permission (check-in/check-out) and the ALREADY-SEEDED {@code attendance.view}
 * (this module's GET endpoints reuse it rather than re-declaring it - see {@code V53__attendance.sql}'s own
 * comment for why), mirroring {@code AdminVacancyController}'s precedent of performing no business logic
 * beyond building/unwrapping the service layer's own Command/View types.
 *
 * <p><strong>Multipart check-in/check-out</strong>, same shape as {@code AdminWorkerFaceEnrollmentController.enroll} -
 * the reference photo as {@code file}, everything else as plain form fields.</p>
 */
@Tag(name = "Admin - Attendance", description = "Online check-in/check-out (1:1 face-verified), a single "
        + "attendance record, and the company-level grace-window/approval-mode setting.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/attendance")
public class AdminAttendanceController {

    private final AttendanceService attendanceService;
    private final AttendanceSettingService settingService;

    public AdminAttendanceController(AttendanceService attendanceService, AttendanceSettingService settingService) {
        this.attendanceService = attendanceService;
        this.settingService = settingService;
    }

    @Operation(summary = "Check in", description = """
            **Permission:** `attendance.record`.

            Multipart form-data: `file` (the live reference photo, 1:1-verified against the assignment's \
            worker), `latitude`/`longitude` (optional GPS), `mockLocation` (device-reported mock-location \
            flag), `deviceId` (optional device identifier).

            **The check-in window:** a shift's check-in opens `EARLIEST_CHECK_IN_HOURS` (a Payroll Setting, \
            2 by default) before it starts and closes when it ends. The check-in belongs to the shift whose \
            window holds it (a night shift belongs to the date it STARTS; when two windows overlap, the next \
            shift wins). Outside every window: **422 `CHECK_IN_CLOSED`**, nothing saved.

            **Validation (422 unless noted):** the assignment must exist (404 otherwise) and currently be \
            ACTIVE; a day still open (checked in, not checked out) refuses the check-in ("check out first") \
            until its check-out closes (its closing time - see Check out) - after that it is flagged as a \
            forgotten check-out and this check-in goes ahead; the shift's date must be one of the \
            assignment's working days, from day 1 to the vacancy's end date; no attendance record may \
            already exist for that date; the photo must 1:1-match the assigned worker (via the face-auth \
            module, which may itself reject the photo for quality/liveness - 422 either way). Last, the \
            assignment is read once more: if it ended during the face check, the check-in is refused as not \
            active and nothing is saved.

            **Day 1** is the first shift whose check-in window was still open when the worker was accepted: \
            the acceptance date (IST), or the vacancy's start date when that is later - unless that shift \
            had already ended at the acceptance; then the next date. It is never dated before the acceptance \
            date. A worker accepted at 01:00 on 2 Dec onto a 22:00-06:00 vacancy starts with the shift of \
            2 Dec (22:00 that evening): a check-in at 01:30 for the shift of 1 Dec, still running, is refused \
            ("The shift of 1 Dec 2026 is outside this assignment's working days (2 Dec 2026 to ...): the \
            worker was accepted at 01:00 on 2 Dec 2026, too late for that shift."). A worker accepted after \
            the vacancy's last shift ended has no working day at all ("This assignment has no working days: \
            ...").

            **Decisions opened** (`approvals` in the response): `LATE_ARRIVAL` for a check-in after the grace \
            when the company's late-arrival mode is MANUAL, otherwise `NORMAL_DAY` when its normal-day mode is \
            MANUAL; `WEEK_OFF_WORK` on a week-off day when that mode is MANUAL.

            Raw GPS/mock-location are stored as facts only - never validated or used to block the \
            check-in (real geofencing does not exist yet).""")
    @Parameter(name = "vacancyApplicationId", description = "The worker's active assignment id.")
    @PostMapping(value = "/{vacancyApplicationId}/check-in", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@authz.has('attendance.record')")
    public ApiResponse<AttendanceResponse> checkIn(
            @PathVariable UUID vacancyApplicationId,
            @Parameter(description = "Live reference photo.", required = true) @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) Double latitude,
            @RequestParam(required = false) Double longitude,
            @RequestParam(defaultValue = "false") boolean mockLocation,
            @RequestParam(required = false) String deviceId) {
        AttendanceFactView view = attendanceService.checkIn(vacancyApplicationId, readBytes(file), file.getContentType(),
                latitude, longitude, mockLocation, deviceId);
        return ApiResponse.ok(toResponse(view));
    }

    @Operation(summary = "Check out", description = """
            **Permission:** `attendance.record`.

            Same multipart shape as check-in. Resolves the assignment's open day automatically (the caller \
            never supplies an attendance id or date). Applies the grace-window paid-to rules and \
            overtime-threshold computation exactly as specified; recorded overtime opens an `OVERTIME` \
            decision when the company's overtime mode is MANUAL (the default).

            **Payroll:** once nothing that holds the whole day waits for a decision (a late arrival, a normal \
            day, and on Piece Rate the units), payroll credits the day in the background moments after the \
            check-out; from then on the day's attendance is locked (a manual entry or units for it are refused \
            with 422 `DAY_CREDITED`; a change goes through a correction request for the day, which another \
            admin approves). A pending `OVERTIME` or `WEEK_OFF_WORK` decision doesn't hold the day \
            back: its extra credit follows when it is approved.

            **The closing time:** a day takes its check-out until the EARLIER of its shift end plus \
            `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (a Payroll Setting, 4 by default) and the moment the next \
            date's check-in opens (that shift's start minus `EARLIEST_CHECK_IN_HOURS`, 2 by default) - never \
            before its own shift end. The cut-off is the value in force on the shift's date, the earliest \
            check-in the one in force on the next date, and the next date counts even when the worker can't \
            work it (a week-off, or after the vacancy's last day). With 4 and 2 hours: 09:00-18:00 closes at \
            22:00; 22:00-06:00 at 10:00 the next day; a 20-hour 06:00-02:00 shift at 04:00, when the next \
            check-in opens; a 24-hour 08:00-08:00 shift at its end, 08:00. At or after the closing time: \
            **422 `CHECK_OUT_CLOSED`** - and the day IS flagged as a forgotten check-out (check-out set to \
            the shift end, no overtime, waiting for an approver, who may move it earlier). That flag is saved \
            even though the request failed. The hourly job flags such a day on its own (5 past every hour), so \
            it is no longer open; a check-out after its closing time still gets the same 422 \
            `CHECK_OUT_CLOSED` while that flag waits for an approver (also for a day an admin flagged, once its \
            closing time has passed). Before the closing time of a day an admin flagged early, or once the flag \
            was decided: 422 "No open check-in to check out of on this assignment."

            **After the assignment ended** (removed, auto-exit, day-1 no-show, extension clash) no check-out \
            is taken. Moments after the ending, in the background, the day still open is flagged as a \
            forgotten check-out, pre-filled at the shift end, or at the moment the assignment ended when \
            that came earlier (an extension clash keeps the shift end). A check-out attempt then gets 422 \
            "No open check-in to check out of on this assignment (it ended at ...)." - or, if it comes \
            before that background step, **422 `CHECK_OUT_CLOSED`** naming the ending, and the attempt \
            flags the day itself (that flag is saved).

            **Validation (422 unless noted):** the assignment must exist (404 otherwise); an open check-in \
            must exist to complete; the photo must 1:1-match the assigned worker.""")
    @Parameter(name = "vacancyApplicationId", description = "The worker's active assignment id.")
    @PostMapping(value = "/{vacancyApplicationId}/check-out", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@authz.has('attendance.record')")
    public ApiResponse<AttendanceResponse> checkOut(
            @PathVariable UUID vacancyApplicationId,
            @Parameter(description = "Live reference photo.", required = true) @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) Double latitude,
            @RequestParam(required = false) Double longitude,
            @RequestParam(defaultValue = "false") boolean mockLocation,
            @RequestParam(required = false) String deviceId) {
        AttendanceFactView view = attendanceService.checkOut(vacancyApplicationId, readBytes(file), file.getContentType(),
                latitude, longitude, mockLocation, deviceId);
        return ApiResponse.ok(toResponse(view));
    }

    @Operation(summary = "Get an attendance record", description = "**Permission:** `attendance.view`.")
    @Parameter(name = "id", description = "Attendance record id.")
    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('attendance.view')")
    public ApiResponse<AttendanceResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(attendanceService.get(id)));
    }

    @Operation(summary = "Get a company's attendance setting", description = """
            **Permission:** `attendance.view`.

            The grace-window/approval-mode setting in force for this company TODAY - its own customized \
            row if one is effective, else the platform-wide default (`companyOverride: false`, \
            `effectiveFrom: null`).""")
    @Parameter(name = "companyId", description = "Company id.")
    @GetMapping("/settings/{companyId}")
    @PreAuthorize("@authz.has('attendance.view')")
    public ApiResponse<AttendanceSettingResponse> getSetting(@PathVariable UUID companyId) {
        return ApiResponse.ok(toSettingResponse(settingService.getEffective(companyId)));
    }

    @Operation(summary = "Update a company's attendance setting", description = """
            **Super-Admin only** - no `attendance.*` permission grants this (same reasoning as \
            `AdminDesignationController`'s gross-pay-cap update: this changes approval-routing/pay- \
            adjacent behavior platform-wide for one company, not a routine `attendance.*`-scoped action).

            Always takes effect from the NEXT day only - never today, never a caller-chosen date (there is \
            no `effectiveFrom` field on the request for exactly that reason). `graceMinutes` must fall \
            within the platform-configured allowed range (400 otherwise). `normalDayApprovalMode` is \
            optional: left out, the mode in force is kept (AUTO for a company that never chose one).""")
    @Parameter(name = "companyId", description = "Company id.")
    @PutMapping("/settings/{companyId}")
    @PreAuthorize("@authz.isSuperAdmin()")
    public ApiResponse<AttendanceSettingResponse> updateSetting(@PathVariable UUID companyId,
            @Valid @RequestBody UpdateAttendanceSettingRequest request) {
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(request.graceMinutes(),
                request.lateArrivalApprovalMode(), request.overtimeApprovalMode(), request.weekOffWorkApprovalMode(),
                request.normalDayApprovalMode());
        return ApiResponse.ok(toSettingResponse(settingService.update(companyId, command)));
    }

    private static AttendanceResponse toResponse(AttendanceFactView v) {
        return new AttendanceResponse(v.id(), v.vacancyApplicationId(), v.attendanceDate(), v.status(), v.entryMethod(),
                v.checkInAt(), v.checkInLatitude(), v.checkInLongitude(), v.checkInMockLocation(), v.checkInDeviceId(),
                v.checkInFaceVerified(), v.checkInFaceScore(), v.checkOutAt(), v.checkOutLatitude(), v.checkOutLongitude(),
                v.checkOutMockLocation(), v.checkOutDeviceId(), v.checkOutFaceVerified(), v.checkOutFaceScore(),
                v.checkOutPrefilled(), v.overtimeMinutes(), v.recordedByAdminId(),
                AttendanceApprovalResponse.from(v.approvals()), v.createdAt());
    }

    private static AttendanceSettingResponse toSettingResponse(AttendanceSettingView v) {
        return new AttendanceSettingResponse(v.companyId(), v.graceMinutes(), v.lateArrivalApprovalMode(),
                v.overtimeApprovalMode(), v.weekOffWorkApprovalMode(), v.normalDayApprovalMode(), v.effectiveFrom(),
                v.companyOverride());
    }

    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new ValidationException("Could not read uploaded file");
        }
    }
}
