package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Filter predicates for the attendance approvals queue, combined via {@code shared.persistence.Specifications.allOf}. */
final class AttendanceApprovalSpecifications {

    private AttendanceApprovalSpecifications() {
    }

    static Specification<AttendanceApproval> hasStatus(ApprovalStatus status) {
        return (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    static Specification<AttendanceApproval> hasSubject(ApprovalSubject subject) {
        return (root, query, cb) -> cb.equal(root.get("subject"), subject);
    }

    static Specification<AttendanceApproval> requestedAtOrBefore(Instant instant) {
        return (root, query, cb) -> cb.lessThanOrEqualTo(root.get("requestedAt"), instant);
    }

    /**
     * Decisions about days of these assignments ({@code null}: any) between these attendance dates ({@code null}: open)
     * - a subquery on {@code attendance}, which holds both columns.
     */
    static Specification<AttendanceApproval> onDays(Set<UUID> vacancyApplicationIds, LocalDate from, LocalDate to) {
        return (root, query, cb) -> {
            Subquery<UUID> days = query.subquery(UUID.class);
            Root<Attendance> attendance = days.from(Attendance.class);
            List<Predicate> where = new ArrayList<>();
            if (vacancyApplicationIds != null) {
                where.add(attendance.get("vacancyApplicationId").in(vacancyApplicationIds));
            }
            if (from != null) {
                where.add(cb.greaterThanOrEqualTo(attendance.get("attendanceDate"), from));
            }
            if (to != null) {
                where.add(cb.lessThanOrEqualTo(attendance.get("attendanceDate"), to));
            }
            days.select(attendance.get("id")).where(where.toArray(Predicate[]::new));
            return root.get("attendanceId").in(days);
        };
    }
}
