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

    /** Locked single-row read for {@code approveAttendance}/{@code markForgottenCheckout} - both read-then-write an EXISTING row, same "serialize concurrent approvals of the same row" reasoning as {@code VacancyRepository#findByIdForUpdate}. */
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

    /** Backs {@code AttendanceService.checkIn}'s "no still-open punch" guard - a worker cannot check in again before checking out of their current open day. */
    boolean existsByVacancyApplicationIdAndCheckOutAtIsNull(UUID vacancyApplicationId);

    /**
     * Locked read of the one currently-OPEN (checked-in, not yet checked-out) row for this assignment -
     * {@code AttendanceService.checkOut} resolves which row to complete through this, not a caller-supplied
     * attendance id or date (the caller only knows "check me out now"; this also naturally handles a
     * midnight-crossing night shift, whose {@code attendanceDate} was already fixed at check-in time to the
     * shift's own start date). Serializes two concurrent check-out attempts for the same assignment.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attendance a where a.vacancyApplicationId = :vacancyApplicationId and a.checkOutAt is null and a.checkInAt is not null")
    Optional<Attendance> findOpenPunchForUpdate(@Param("vacancyApplicationId") UUID vacancyApplicationId);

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
     * Backs {@code attendance.application.lookup.AttendanceLookupServiceImpl#countDistinctWorkedDays} -
     * the uniform module's free-uniform-eligibility threshold (requirement #1). DB-side COUNT DISTINCT,
     * never loads rows into Java.
     */
    @Query("select count(distinct a.attendanceDate) from Attendance a where a.vacancyApplicationId in :vacancyApplicationIds and a.status = :status")
    long countDistinctAttendanceDateByVacancyApplicationIdInAndStatus(
            @Param("vacancyApplicationIds") Collection<UUID> vacancyApplicationIds, @Param("status") AttendanceStatus status);
}
