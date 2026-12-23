package in.anytimework.atwbackend.attendance.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The single repository over the {@code attendance} table (see {@link Attendance}'s own class Javadoc on
 * its consolidation history). {@link JpaSpecificationExecutor} backs the daily-report's dynamic filter
 * combination (mirrors {@code VacancyRepository}'s identical use for {@code VacancyService.list}).
 */
public interface AttendanceRepository extends JpaRepository<Attendance, UUID>, JpaSpecificationExecutor<Attendance> {

    /** Backs {@code AttendanceService.checkIn}'s "one check-in per day" guard - one calendar day = one attendance record. */
    Optional<Attendance> findByVacancyApplicationIdAndAttendanceDate(UUID vacancyApplicationId, LocalDate attendanceDate);

    /**
     * Locked read of an existing (vacancyApplicationId, attendanceDate) row, for {@code
     * ManualAttendanceService.recordManualAttendance}'s read-then-write correction path - serializes two
     * concurrent corrections of the SAME day/assignment. Does NOT protect the first-ever-insert race for a
     * brand new row (there is nothing to lock yet); the UNIQUE(vacancy_application_id, attendance_date)
     * constraint is the backstop for that specific case - see {@code ManualAttendanceService}'s own
     * Javadoc.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attendance a where a.vacancyApplicationId = :vacancyApplicationId and a.attendanceDate = :attendanceDate")
    Optional<Attendance> findByVacancyApplicationIdAndAttendanceDateForUpdate(
            @Param("vacancyApplicationId") UUID vacancyApplicationId, @Param("attendanceDate") LocalDate attendanceDate);

    /** Locked single-row read for the writes on an EXISTING day (flagging a forgotten check-out, units, deciding its requests) - every writer locks the day first, then its decisions, so concurrent changes to one day queue up (same reasoning as {@code VacancyRepository#findByIdForUpdate}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attendance a where a.id = :id")
    Optional<Attendance> findByIdForUpdate(@Param("id") UUID id);

    /**
     * One worker's (or one assignment's) attendance across a date range, oldest first - backs the monthly
     * register grid report for BOTH its filter modes: a single {@code vacancyApplicationId} (pass a
     * one-element collection) or a worker's resolved set of {@code vacancyApplicationId}s across the month
     * (see {@code AttendanceReportService}). The payroll sweep reads one assignment's days to walk with it too (one
     * query per assignment, never one per day).
     */
    List<Attendance> findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
            Collection<UUID> vacancyApplicationIds, LocalDate from, LocalDate to);

    /**
     * Locked read of this assignment's OPEN days (checked in, not yet checked out), oldest first - normally none or
     * one. Check-out completes the open day through this (the caller only knows "check me out now"; a night shift's
     * date was fixed at check-in), and check-in refuses while one still takes its check-out or flags it as a
     * forgotten check-out once that has closed (payroll redesign step 1h-2, plan §18 AO-Q1). A close-out absence has
     * no check-in, so it is never "open" (before step 1h-2 the check-in guard missed that and refused every check-in
     * after an absence). Served by {@code idx_attendance_open_check_in}. Serializes two concurrent punches of the same
     * assignment. The ending's listener locks an ended assignment's open days through it too, to flag them as forgotten
     * check-outs ({@code AttendanceService#flagForgottenCheckouts}, plan §18 AO-Q3).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attendance a where a.vacancyApplicationId = :vacancyApplicationId "
            + "and a.checkInAt is not null and a.checkOutAt is null order by a.attendanceDate asc")
    List<Attendance> findOpenCheckInsForUpdate(@Param("vacancyApplicationId") UUID vacancyApplicationId);

    /** Whether this assignment has an open day (checked in, not checked out) on a date other than {@code date}: a manual entry without a check-out may not open a second one. */
    @Query("select count(a) > 0 from Attendance a where a.vacancyApplicationId = :vacancyApplicationId "
            + "and a.checkInAt is not null and a.checkOutAt is null and a.attendanceDate <> :date")
    boolean existsOpenCheckInOnOtherDate(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                         @Param("date") LocalDate date);

    /**
     * The most recent N attendance rows for one assignment, newest first - backs the 3-consecutive-
     * unannounced-absence auto-exit check ({@code pageable} of size 3) and is deliberately general (any N)
     * since the governing spec's own auto-exit threshold ({@code PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS})
     * is admin-configurable, not hardcoded to 3.
     */
    List<Attendance> findByVacancyApplicationIdOrderByAttendanceDateDesc(UUID vacancyApplicationId, Pageable pageable);

    /** The latest {@code attendanceDate} recorded for this assignment (today's check-in included); empty when it has no row at all yet - {@code closeOutMissedDays}'s day-1 no-show check. */
    @Query("select max(a.attendanceDate) from Attendance a where a.vacancyApplicationId = :vacancyApplicationId")
    Optional<LocalDate> findLatestAttendanceDate(@Param("vacancyApplicationId") UUID vacancyApplicationId);

    /**
     * The dates from {@code from} to {@code to} (both included) that already have a row for this assignment, in one
     * query: {@code closeOutMissedDays} fills every other working day of that range, also one behind a later check-in.
     * Served by the {@code (vacancy_application_id, attendance_date)} unique index.
     */
    @Query("select a.attendanceDate from Attendance a where a.vacancyApplicationId = :vacancyApplicationId "
            + "and a.attendanceDate between :from and :to")
    List<LocalDate> findAttendanceDatesBetween(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                               @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * The latest {@code attendanceDate} recorded for this assignment on or before {@code date}; empty when it has no
     * row by then. The payroll sweep uses it to find an ended assignment's leaving day (the absence that triggered an
     * auto-exit, or whether the worker has a row on the day the assignment ended). Served by the
     * {@code (vacancy_application_id, attendance_date)} unique index.
     */
    @Query("select max(a.attendanceDate) from Attendance a where a.vacancyApplicationId = :vacancyApplicationId "
            + "and a.attendanceDate <= :date")
    Optional<LocalDate> findLatestAttendanceDateOnOrBefore(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                                           @Param("date") LocalDate date);

    /** How many {@code ON_LEAVE_PAID} days are on file - each credits one shift's paid minutes toward the trial-period worked-minutes clock (see {@code AttendanceService#isTrialPassed}). */
    long countByVacancyApplicationIdAndStatus(UUID vacancyApplicationId, AttendanceStatus status);

    /**
     * One page of an assignment's rows in one status, oldest first - the trial clock reads its {@code PRESENT} days a
     * page at a time and stops once the trial is passed ({@code AttendanceService#isTrialPassed}), so it never loads a
     * long assignment's whole history. Backed by {@code uq_attendance_vacancy_application_date}.
     */
    List<Attendance> findByVacancyApplicationIdAndStatusOrderByAttendanceDateAsc(UUID vacancyApplicationId,
                                                                                AttendanceStatus status, Pageable pageable);

    /**
     * Backs {@code attendance.application.lookup.AttendanceLookupServiceImpl#countDistinctWorkedDays} - the uniform
     * module's free-uniform-eligibility threshold: the distinct dates the worker was present, leaving out a manual
     * entry still waiting for its decision (it may yet be rejected, and a rejected one is an absence - plan §18 AN-2).
     * A face-verified punch counts even while its other decisions wait. DB-side COUNT DISTINCT, never loads rows.
     */
    @Query("select count(distinct a.attendanceDate) from Attendance a where a.vacancyApplicationId in :vacancyApplicationIds "
            + "and a.status = in.anytimework.atwbackend.attendance.domain.AttendanceStatus.PRESENT "
            + "and not exists (select ap.id from AttendanceApproval ap where ap.attendanceId = a.id "
            + "and ap.supersededAt is null "
            + "and ap.subject = in.anytimework.atwbackend.attendance.domain.ApprovalSubject.MANUAL_ENTRY "
            + "and ap.status = in.anytimework.atwbackend.attendance.domain.ApprovalStatus.PENDING)")
    long countDistinctConfirmedPresentDates(@Param("vacancyApplicationIds") Collection<UUID> vacancyApplicationIds);
}
