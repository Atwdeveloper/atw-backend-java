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

            **Validation (422 unless noted):** the assignment must exist and currently be ACTIVE; a day still \
            open (checked in, not checked out) refuses the check-in until its check-out closes \
            (`FORGOTTEN_CHECKOUT_CUTOFF_HOURS` after its shift end) - after that it is flagged as a forgotten \
            check-out and this check-in goes ahead; the shift's date must be one of the assignment's working \
            days; no attendance record may already exist for that date; the photo must 1:1-match the \
            assigned worker (checked last, via the face-auth module, which may itself reject the photo for \
            quality/liveness - 422 either way).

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

            **The cut-off:** a check-out is taken until `FORGOTTEN_CHECKOUT_CUTOFF_HOURS` (a Payroll Setting, \
            4 by default) after the shift end. At or after it: **422 `CHECK_OUT_CLOSED`** - and the day IS \
            flagged as a forgotten check-out (check-out set to the shift end, no overtime, waiting for an \
            approver, who may move it earlier). That flag is saved even though the request failed.

            **Validation (422):** the assignment must exist; an open check-in must exist to complete; the \
            photo must 1:1-match the assigned worker.""")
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
