package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/** Dynamic filter predicates for the daily attendance report - same per-filter {@link Specification} pattern as {@code vacancy.application.VacancySpecifications}, combined via {@code shared.persistence.Specifications.allOf}. */
final class AttendanceSpecifications {

    private AttendanceSpecifications() {
    }

    static Specification<Attendance> hasAttendanceDate(LocalDate date) {
        return (root, query, cb) -> cb.equal(root.get("attendanceDate"), date);
    }

    static Specification<Attendance> hasStatus(AttendanceStatus status) {
        return (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    static Specification<Attendance> hasApprovalStatus(ApprovalStatus approvalStatus) {
        return (root, query, cb) -> cb.equal(root.get("approvalStatus"), approvalStatus);
    }

    static Specification<Attendance> hasVacancyApplicationIdIn(Set<UUID> vacancyApplicationIds) {
        return (root, query, cb) -> root.get("vacancyApplicationId").in(vacancyApplicationIds);
    }
}
