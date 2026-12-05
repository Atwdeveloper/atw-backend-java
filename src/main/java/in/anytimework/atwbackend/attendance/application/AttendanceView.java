package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * RESTORED 2026-12-01: this file was briefly, accidentally overwritten by a concurrently-running agent's
 * own, differently-shaped record of the same name (working in the same module at the same time, with no
 * way to coordinate) - the original content below has been reconstructed from its two actual call sites
 * ({@code AttendanceReportService#toView}, {@code ManualAttendanceService#toDetailView}), which between
 * them pin down every field's name, type, and order unambiguously. Flagging this explicitly per CLAUDE.md
 * section 9's "do not hide problems" directive - please verify this reconstruction against your own intent
 * for this type.
 *
 * <p>One row of a daily/monthly attendance report or an admin manual-entry/approval detail view -
 * worker/entry-method/approval context flattened onto the raw {@code attendance} row for display, batch-
 * resolved per page/range (never once per row) by each of this record's two callers.</p>
 */
public record AttendanceView(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        String workerCode,
        String workerName,
        LocalDate attendanceDate,
        AttendanceStatus status,
        EntryMethod entryMethod,
        Instant checkInAt,
        Instant checkOutAt,
        boolean checkOutPrefilled,
        Integer overtimeMinutes,
        ApprovalStatus approvalStatus,
        ApprovalReason approvalReason,
        boolean bulkEntry,
        /** PIECE_RATE-only: null until recorded - see {@code Attendance#recordUnitsCompleted}'s own Javadoc. */
        BigDecimal unitsCompleted,
        /** {@link #unitsCompleted}'s own SEPARATE approval track - null until a units figure is first recorded. */
        ApprovalStatus unitsApprovalStatus
) {
}
