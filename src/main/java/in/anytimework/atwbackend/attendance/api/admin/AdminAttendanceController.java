package in.anytimework.atwbackend.attendance.api.admin;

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

            **Validation (422 unless noted):** the assignment must exist and currently be ACTIVE; no \
            already-open check-in may exist for it; the photo must 1:1-match the assigned worker (checked \
            via the face-auth module, which may itself reject the photo for quality/liveness - 422 either \
            way); no attendance record may already exist for the resolved calendar date (a night shift \
            belongs to the date it STARTS).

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

            Same multipart shape as check-in. Resolves the assignment's one currently-open punch \
            automatically (the caller never supplies an attendance id or date). Applies the grace-window \
            paid-to rules and overtime-threshold computation exactly as specified, and may route this day \
            to pending approval if it triggered overtime and the company's overtime-approval-mode is \
            MANUAL.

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
            `AdminDesignationController`'s statutory-settings update: this changes approval-routing/pay- \
            adjacent behavior platform-wide for one company, not a routine `attendance.*`-scoped action).

            Always takes effect from the NEXT day only - never today, never a caller-chosen date (there is \
            no `effectiveFrom` field on the request for exactly that reason). `graceMinutes` must fall \
            within the platform-configured allowed range (400 otherwise).""")
    @Parameter(name = "companyId", description = "Company id.")
    @PutMapping("/settings/{companyId}")
    @PreAuthorize("@authz.isSuperAdmin()")
    public ApiResponse<AttendanceSettingResponse> updateSetting(@PathVariable UUID companyId,
            @Valid @RequestBody UpdateAttendanceSettingRequest request) {
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(request.graceMinutes(),
                request.lateArrivalApprovalMode(), request.overtimeApprovalMode(), request.weekOffWorkApprovalMode());
        return ApiResponse.ok(toSettingResponse(settingService.update(companyId, command)));
    }

    private static AttendanceResponse toResponse(AttendanceFactView v) {
        return new AttendanceResponse(v.id(), v.vacancyApplicationId(), v.attendanceDate(), v.status(), v.entryMethod(),
                v.checkInAt(), v.checkInLatitude(), v.checkInLongitude(), v.checkInMockLocation(), v.checkInDeviceId(),
                v.checkInFaceVerified(), v.checkInFaceScore(), v.checkOutAt(), v.checkOutLatitude(), v.checkOutLongitude(),
                v.checkOutMockLocation(), v.checkOutDeviceId(), v.checkOutFaceVerified(), v.checkOutFaceScore(),
                v.overtimeMinutes(), v.approvalStatus(), v.approvalReason(), v.approvedByAdminId(), v.approvedAt(),
                v.recordedByAdminId(), v.createdAt());
    }

    private static AttendanceSettingResponse toSettingResponse(AttendanceSettingView v) {
        return new AttendanceSettingResponse(v.companyId(), v.graceMinutes(), v.lateArrivalApprovalMode(),
                v.overtimeApprovalMode(), v.weekOffWorkApprovalMode(), v.effectiveFrom(), v.companyOverride());
    }

    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new ValidationException("Could not read uploaded file");
        }
    }
}
