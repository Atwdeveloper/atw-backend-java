package in.anytimework.atwbackend.payroll.changenotice.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The payroll change notices ({@link PayrollChangeNotice}, V88; payroll redesign step 2d). The admin list filters them
 * with specifications.
 */
public interface PayrollChangeNoticeRepository extends JpaRepository<PayrollChangeNotice, UUID>,
        JpaSpecificationExecutor<PayrollChangeNotice> {

    /**
     * Adds a change's notice of this kind as PENDING unless it already exists: the one-notice-per-change-and-kind key
     * makes this safe when two runs start at the same moment (the second adds nothing), and an existing row keeps its
     * state. 1 when it was added, 0 when it was already there.
     *
     * @param sourceKind    the {@link ChangeSourceKind}'s name
     * @param noticeKind    the {@link ChangeNoticeKind}'s name
     * @param effectiveFrom the date the change starts
     * @param lateNotice    whether it was saved as a late government notice (never with REMINDER: the table's CHECK)
     * @param title         what the change is, at most {@value PayrollChangeNotice#TITLE_MAX_LENGTH} characters
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO payroll_change_notice (id, source_kind, source_id, notice_kind, effective_from, "
            + "late_notice, title, status, companies_notified, created_at, updated_at, created_by, version) "
            + "VALUES (gen_random_uuid(), :sourceKind, :sourceId, :noticeKind, :effectiveFrom, :lateNotice, :title, "
            + "'PENDING', 0, now(), now(), 'system', 0) "
            + "ON CONFLICT ON CONSTRAINT uq_payroll_change_notice DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(@Param("sourceKind") String sourceKind, @Param("sourceId") UUID sourceId,
                       @Param("noticeKind") String noticeKind, @Param("effectiveFrom") LocalDate effectiveFrom,
                       @Param("lateNotice") boolean lateNotice, @Param("title") String title);

    /** A change's notice of one kind; empty when it has none. */
    Optional<PayrollChangeNotice> findBySourceKindAndSourceIdAndNoticeKind(ChangeSourceKind sourceKind, UUID sourceId,
                                                                         ChangeNoticeKind noticeKind);

    /** Whether a change has a notice of this kind (e.g. a withdrawal), whatever its status. */
    boolean existsBySourceKindAndSourceIdAndNoticeKind(ChangeSourceKind sourceKind, UUID sourceId,
                                                       ChangeNoticeKind noticeKind);

    /**
     * A change's notice of one kind, read fresh and locked ({@code SELECT … FOR UPDATE}) until the transaction ends;
     * empty when it has none. Call it before the row is loaded in the transaction any other way.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT n FROM PayrollChangeNotice n WHERE n.sourceKind = :sourceKind AND n.sourceId = :sourceId "
            + "AND n.noticeKind = :noticeKind")
    Optional<PayrollChangeNotice> lockBySourceKindAndSourceIdAndNoticeKind(@Param("sourceKind") ChangeSourceKind sourceKind,
                                                                         @Param("sourceId") UUID sourceId,
                                                                         @Param("noticeKind") ChangeNoticeKind noticeKind);

    /**
     * The change notices due a reminder today, by the change's date: notices of changes not saved late that went out
     * (DONE), whose change starts in the next {@code days} days ({@code today < effective_from <= lastDate}), whose notice
     * was created (in India) before the window opened ({@code effective_from - days}: a change saved inside it was just
     * announced), and whose change has no reminder that went out and no withdrawal. A reminder still PENDING (a run that
     * failed) is picked again, and finished by the next run.
     *
     * @param today    the day the job runs (India)
     * @param lastDate {@code today + days}: the last date a change may start on to be reminded today
     * @param days     how many days before its date a change is reminded
     */
    @Query(value = """
            SELECT n.id
            FROM payroll_change_notice n
            WHERE n.notice_kind = 'CHANGE' AND NOT n.late_notice AND n.status = 'DONE'
              AND n.source_kind <> 'FESTIVAL'
              AND n.effective_from > :today AND n.effective_from <= :lastDate
              AND CAST(n.created_at AT TIME ZONE 'Asia/Kolkata' AS DATE) < n.effective_from - CAST(:days AS INTEGER)
              AND NOT EXISTS (SELECT 1 FROM payroll_change_notice r
                              WHERE r.source_kind = n.source_kind AND r.source_id = n.source_id
                                AND r.notice_kind = 'REMINDER' AND r.status = 'DONE')
              AND NOT EXISTS (SELECT 1 FROM payroll_change_notice w
                              WHERE w.source_kind = n.source_kind AND w.source_id = n.source_id
                                AND w.notice_kind = 'WITHDRAWN')
            ORDER BY n.effective_from, n.created_at, n.id
            """, nativeQuery = true)
    List<UUID> findIdsDueReminder(@Param("today") LocalDate today, @Param("lastDate") LocalDate lastDate,
                                  @Param("days") int days);
}
