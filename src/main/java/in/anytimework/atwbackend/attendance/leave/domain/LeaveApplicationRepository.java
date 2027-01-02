package in.anytimework.atwbackend.attendance.leave.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveApplicationRepository extends JpaRepository<LeaveApplication, UUID> {

    Optional<LeaveApplication> findByVacancyApplicationIdAndLeaveDate(UUID vacancyApplicationId, LocalDate leaveDate);

    /** Backs {@code LeaveApplicationService.hasApprovedOrPendingLeave} - "is this date covered by a leave application that is not (yet, or ever) rejected". */
    boolean existsByVacancyApplicationIdAndLeaveDateAndStatusNot(UUID vacancyApplicationId, LocalDate leaveDate, LeaveApplicationStatus excludedStatus);

    Page<LeaveApplication> findByVacancyApplicationId(UUID vacancyApplicationId, Pageable pageable);

    /**
     * The assignment's leave days from {@code from} to {@code to} (both included) that drew Earned Leave
     * ({@code elApplied}): paid leave, never an unpaid absence. Backs the facts of a Salary month's month-end
     * adjustment (payroll redesign step 2b, {@code attendance.application.SalaryMonthPoster}): one query per
     * assignment-month, on the {@code (vacancy_application_id, leave_date)} unique key.
     */
    List<LeaveApplication> findByVacancyApplicationIdAndLeaveDateBetweenAndElAppliedTrue(UUID vacancyApplicationId,
                                                                                        LocalDate from, LocalDate to);

    /** The assignment's leave days from {@code from} to {@code to} whose EL went back for a removed day (step 2h, BB-9). */
    List<LeaveApplication> findByVacancyApplicationIdAndLeaveDateBetweenAndElReturnedForRemovedDayTrue(
            UUID vacancyApplicationId, LocalDate from, LocalDate to);

    /**
     * The assignments among {@code vacancyApplicationIds} with a leave application in one of {@code statuses} on
     * {@code date} (step 2h: who was on approved leave on a cancelled vacancy's first removed day).
     */
    @Query("select l.vacancyApplicationId from LeaveApplication l where l.vacancyApplicationId in :ids "
            + "and l.leaveDate = :date and l.status in :statuses")
    List<UUID> findApplicationIdsOnLeave(@Param("ids") java.util.Collection<UUID> vacancyApplicationIds,
                                         @Param("date") LocalDate date,
                                         @Param("statuses") java.util.Collection<LeaveApplicationStatus> statuses);

    /**
     * The silent-approval resolver's work list (spec §7.6 "no response = approved leave"; run nightly since payroll
     * redesign step 1h-4): the ids of the still-undecided applications dated on or before {@code through}, oldest first.
     * Ids only: the resolver locks and re-checks each one in its own transaction.
     */
    @Query("select l.id from LeaveApplication l "
            + "where l.status = in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus.PENDING "
            + "and l.leaveDate <= :through order by l.leaveDate asc, l.id asc")
    List<UUID> findPendingIdsDatedOnOrBefore(@Param("through") LocalDate through);

    /**
     * The pending, approved and silently approved applications dated on one of {@code dates}, for the festival
     * calendar's Earned Leave check (payroll redesign step 2f, plan §18 AY-6): ids only, each is locked and checked
     * again. Pending ones too, so a decision being made while a festival is saved is waited for and checked once it
     * commits. Uses the partial index {@code idx_leave_application_festival_check_leave_date} (V97).
     */
    @Query("select l.id from LeaveApplication l where l.leaveDate in :dates and l.status in ("
            + "in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus.PENDING, "
            + "in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus.APPROVED, "
            + "in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus.SILENTLY_APPROVED) "
            + "order by l.leaveDate asc, l.id asc")
    List<UUID> findIdsOnDatesForFestivalCheck(@Param("dates") java.util.Collection<LocalDate> dates);

    /** Locked single-row read for {@code decide}/{@code resolveSilentApproval} - serializes a concurrent double-decision on the same application (e.g. two admins deciding it at once, or a decision racing the silent-approval sweep). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LeaveApplication l where l.id = :id")
    Optional<LeaveApplication> findByIdForUpdate(@Param("id") UUID id);
}
