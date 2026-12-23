package in.anytimework.atwbackend.attendance.domain;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads and moves an assignment's settled mark ({@link AttendancePayProgress}; payroll redesign step 1h-3). Every employed
 * day up to the mark is credited in full or pays nothing; the mark never passes a row-less working day of an active
 * assignment, and a manual entry on or before the mark moves it back.
 *
 * <p>Deliberately a plain {@link Repository}, not a {@code JpaRepository}: the mark is changed only by
 * {@link #advance}, which never moves it backward, and {@link #moveBack}, which never moves it forward, so no caller can
 * save an arbitrary date over it. Both are single SQL statements that PostgreSQL makes safe under concurrency (the row
 * lock of the upsert or the update), and both carry {@code @Transactional}: they join the caller's transaction, or run
 * in their own when there is none.</p>
 */
public interface AttendancePayProgressRepository extends Repository<AttendancePayProgress, UUID> {

    /** The assignment's settled mark; empty while it has none (the walk and the close-out then start at day 1). */
    @Query("select p.settledThrough from AttendancePayProgress p where p.vacancyApplicationId = :vacancyApplicationId")
    Optional<LocalDate> findSettledThrough(@Param("vacancyApplicationId") UUID vacancyApplicationId);

    /**
     * Moves the mark FORWARD to {@code settledThrough}, creating it the first time: one upsert ({@code INSERT ... ON
     * CONFLICT (vacancy_application_id) DO UPDATE ... WHERE} the stored date is earlier). A mark already at or after
     * {@code settledThrough} is left as it is, so two walks finishing at once keep the later date whatever order they
     * commit in.
     *
     * @return 1 when the mark was created or moved forward, 0 when it already stood at or after that date
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO attendance_pay_progress (id, vacancy_application_id, settled_through, created_at, "
            + "updated_at, created_by, version) "
            + "VALUES (gen_random_uuid(), :vacancyApplicationId, :settledThrough, now(), now(), 'system', 0) "
            + "ON CONFLICT (vacancy_application_id) DO UPDATE SET settled_through = EXCLUDED.settled_through, "
            + "updated_at = now(), updated_by = 'system', version = attendance_pay_progress.version + 1 "
            + "WHERE attendance_pay_progress.settled_through < EXCLUDED.settled_through", nativeQuery = true)
    int advance(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                @Param("settledThrough") LocalDate settledThrough);

    /**
     * Moves the mark BACK to {@code settledThrough}: a manual entry on or before the mark (the day it enters is no
     * longer settled), or the check before settling finding an earlier day still waiting. Does nothing when the mark is
     * already at or before that date, or when there is no mark.
     *
     * @return 1 when the mark moved back, 0 otherwise
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE attendance_pay_progress SET settled_through = :settledThrough, updated_at = now(), "
            + "updated_by = 'system', version = version + 1 "
            + "WHERE vacancy_application_id = :vacancyApplicationId AND settled_through > :settledThrough",
            nativeQuery = true)
    int moveBack(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                 @Param("settledThrough") LocalDate settledThrough);
}
