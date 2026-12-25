package in.anytimework.atwbackend.attendance.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The {@code attendance_approval} table (payroll redesign step 1h-2). Every write happens while the day's
 * {@code attendance} row is locked ({@code AttendanceRepository}'s {@code ...ForUpdate} reads), so two requests on the
 * same day never race; {@code uq_attendance_approval_current} is the backstop. {@link JpaSpecificationExecutor} backs
 * the approvals queue's filters.
 */
public interface AttendanceApprovalRepository extends JpaRepository<AttendanceApproval, UUID>,
        JpaSpecificationExecutor<AttendanceApproval> {

    /** One day's current decisions (one per subject at most). */
    List<AttendanceApproval> findByAttendanceIdAndSupersededAtIsNull(UUID attendanceId);

    /** The current decisions of several days at once: one query per page of days, never one per day. */
    List<AttendanceApproval> findByAttendanceIdInAndSupersededAtIsNull(Collection<UUID> attendanceIds);

    /** One day's current decision of one subject, if any. */
    Optional<AttendanceApproval> findByAttendanceIdAndSubjectAndSupersededAtIsNull(UUID attendanceId,
                                                                                ApprovalSubject subject);

    /** One day's whole history, superseded decisions included, oldest first (the detail view). */
    List<AttendanceApproval> findByAttendanceIdOrderByCreatedAtAsc(UUID attendanceId);

    /** The day a decision belongs to, without loading the decision: approve and reject lock that day first. */
    @Query("select ap.attendanceId from AttendanceApproval ap where ap.id = :id")
    Optional<UUID> findAttendanceIdById(@Param("id") UUID id);

    /** Locked read of one decision, taken after its day's row is locked (the same order every writer uses). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select ap from AttendanceApproval ap where ap.id = :id")
    Optional<AttendanceApproval> findByIdForUpdate(@Param("id") UUID id);

    /**
     * The billing-day approvals' work list (payroll redesign step 1h-4, plan §18 AL-7): the ids of the pending requests
     * whose day is before {@code before} (the 1st of the billing month, so every earlier month), oldest day first. Ids
     * only: each is then locked and decided in its own transaction, like an admin's approval. Correction requests are
     * left out: billing day never approves one (step 2a-2, AS-17, AS-57). The entity and V84's
     * {@code chk_attendance_approval_correction_not_system} refuse it too; a waiting one shows as overdue in the queue.
     */
    @Query("select ap.id from AttendanceApproval ap join Attendance a on a.id = ap.attendanceId "
            + "where ap.status = in.anytimework.atwbackend.attendance.domain.ApprovalStatus.PENDING "
            + "and ap.subject <> in.anytimework.atwbackend.attendance.domain.ApprovalSubject.CORRECTION "
            + "and a.attendanceDate < :before order by a.attendanceDate asc, ap.requestedAt asc, ap.id asc")
    List<UUID> findPendingIdsOnDaysBefore(@Param("before") LocalDate before);

    /**
     * Pending decisions per subject, and how many of them are overdue (asked for at or before {@code overdueBefore}).
     * Correction requests count like the others, so one nobody decided shows as overdue (AS-17).
     */
    @Query("select ap.subject as subject, count(ap) as pending, "
            + "sum(case when ap.requestedAt <= :overdueBefore then 1 else 0 end) as overdue "
            + "from AttendanceApproval ap where ap.status = in.anytimework.atwbackend.attendance.domain.ApprovalStatus.PENDING "
            + "group by ap.subject")
    List<SubjectCount> countPendingBySubject(@Param("overdueBefore") Instant overdueBefore);

    /** {@link #countPendingBySubject} for the days of some assignments only (a company's or a vacancy's). */
    @Query("select ap.subject as subject, count(ap) as pending, "
            + "sum(case when ap.requestedAt <= :overdueBefore then 1 else 0 end) as overdue "
            + "from AttendanceApproval ap where ap.status = in.anytimework.atwbackend.attendance.domain.ApprovalStatus.PENDING "
            + "and ap.attendanceId in (select a.id from Attendance a where a.vacancyApplicationId in :vacancyApplicationIds) "
            + "group by ap.subject")
    List<SubjectCount> countPendingBySubjectForAssignments(@Param("overdueBefore") Instant overdueBefore,
                                                           @Param("vacancyApplicationIds") Collection<UUID> vacancyApplicationIds);

    /** One row of the pending counts. */
    interface SubjectCount {
        ApprovalSubject getSubject();

        long getPending();

        long getOverdue();
    }
}
