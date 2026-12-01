package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Filters for the daily attendance report - {@code attendanceDate} is REQUIRED (validated by {@code
 * AttendanceReportService}, not Bean Validation, since it depends on which of the two report endpoints
 * called in; this record itself is a plain filter bag, same "optional unless the service says otherwise"
 * shape as {@code vacancy.application.VacancySearchCriteria}). At most one of {@code vacancyApplicationId}/
 * {@code vacancyId}/{@code companyId} is actually used - the MOST SPECIFIC one given wins (application >
 * vacancy > company); see {@code AttendanceReportService#resolveVacancyApplicationIdFilter} for exactly
 * how each expands into the underlying {@code vacancy_application_id} column this table can actually
 * filter on (resolved via {@code vacancy.application.lookup.VacancyApplicationLookupService}, never a
 * cross-module repository reach).
 */
public record AttendanceSearchCriteria(
        LocalDate attendanceDate,
        UUID vacancyApplicationId,
        UUID vacancyId,
        UUID companyId,
        AttendanceStatus status,
        ApprovalStatus approvalStatus
) {
}
