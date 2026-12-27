package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

/**
 * The Super Admin's pay terms changes of running vacancies ({@link VacancyPayChange}, V89; payroll redesign step 2e).
 */
public interface VacancyPayChangeRepository extends JpaRepository<VacancyPayChange, UUID> {

    /** The first key of the step 2e lock (see {@link #lockChanges}). */
    int LOCK_CLASS_ID = 7300;

    /** The second key of the step 2e lock (see {@link #lockChanges}). */
    int LOCK_OBJECT_ID = 2;

    /**
     * Takes a Postgres transaction-scoped advisory lock on the two keys ({@code pg_advisory_xact_lock(int, int)}),
     * held until COMMIT or ROLLBACK. Call {@link #lockChanges} rather than this.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:classId, :objectId)", nativeQuery = true)
    void advisoryLock(@Param("classId") int classId, @Param("objectId") int objectId);

    /**
     * Serialises every step 2e save and cancel, held until the transaction ends (COMMIT or ROLLBACK). Two Super Admins
     * changing pay terms at once run one after the other: the basis periods a save re-reads under the lock stay true
     * until it commits, and a cancel can't race the save of a later change. Pay terms changes are rare, so one key for
     * all of them costs nothing.
     *
     * <p>It uses the two-int form of {@code pg_advisory_xact_lock} ({@link #LOCK_CLASS_ID}, {@link #LOCK_OBJECT_ID}).
     * PostgreSQL keeps the two-int keys and the single-bigint keys in separate key spaces that never overlap
     * (PostgreSQL docs, "Advisory Lock Functions"), so this lock can never collide with payroll's other advisory locks,
     * which all use single bigint keys.</p>
     */
    default void lockChanges() {
        advisoryLock(LOCK_CLASS_ID, LOCK_OBJECT_ID);
    }
}
