package in.anytimework.atwbackend.payroll.credit.application;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Finds the days a late government notice may owe arrears on (payroll redesign step 2a-3; plan §18 AT-1, AT-15), a
 * page at a time, for {@link LateNoticeArrearsServiceImpl}: the (day, assignment) pairs of the original credits
 * (not corrections, not forfeited) dated in the notice's range whose day has a statutory line of the notice's category
 * priced on another rate row than the notice's (on any credit of the day that isn't forfeited, corrections included),
 * and no arrears header for the notice yet. A month-end adjustment (step 2b) is never one of those credits: it is a
 * month line, not a day, and has no statutory line. It is left out by type as well, so on its own it never makes its
 * date a candidate day.
 *
 * <p><b>Why these days.</b> A saved credit's lines name the rate rows it was priced on and never change, so a day whose
 * lines all name the notice's rows was priced under the notice already (nothing owed). The corrections' lines count
 * too: a correction can add a row its original had no line for (its base was 0 then). A day with an arrears header
 * for the notice was posted, by this pass or an earlier one. A day that only got rows flagged for staff has no header,
 * so a later run of a notice still pending looks at it again (the poster raises its anomaly only once). The poster
 * decides each day for itself under the assignment's lock; this list only narrows the days to look at.</p>
 *
 * <p><b>Paging.</b> Pages of {@value #PAGE_SIZE} by a keyset on (assignment, day), in the database's order (a uuid
 * orders by its bytes, the order of its lower-case text): a page starts after the last pair of the previous one, so
 * the days posted meanwhile (which leave the list) never make it skip one. The pass calls it outside any transaction,
 * so no connection or lock is held between pages. It reads plain columns, so nothing is loaded into the persistence
 * context.</p>
 *
 * <p><b>Scale</b> (AT-15). The keyset is in the order of {@code idx_payroll_credit_app_date} (assignment, day), so
 * each page carries on along that index from where the previous one stopped: a whole pass reads the index once, the
 * days outside the notice's range skipped on the index itself, instead of scanning the credits again for every page
 * (no index starts with the day). Each candidate's day is checked through the same index and its lines through
 * {@code uq_payroll_credit_statutory_credit_component}. A notice covering very many credits still takes a while; it
 * runs on the async executor or the nightly job, never in a request.</p>
 */
@Component
class LateNoticeCandidateDays {

    /** How many days one page holds. */
    static final int PAGE_SIZE = 200;

    /** The end of an open range (a notice whose category has no later version yet). */
    static final LocalDate OPEN_END = LocalDate.of(9999, 12, 31);

    /** Below every uuid: the first page's keyset starts here (with the day before the range). */
    private static final UUID LOWEST_ID = new UUID(0L, 0L);

    private static final String QUERY = """
            SELECT DISTINCT c.vacancy_application_id, c.credit_date
            FROM payroll_credit c
            WHERE c.credit_type NOT IN ('CORRECTION', 'MONTH_END_ADJUSTMENT', 'ROUNDING')
              AND c.status <> 'FORFEITED'
              AND c.credit_date >= :fromDate
              AND c.credit_date < :toDate
              AND (c.vacancy_application_id, c.credit_date) > (:afterId, :afterDate)
              AND EXISTS (SELECT 1 FROM payroll_credit k
                          JOIN payroll_credit_statutory s ON s.payroll_credit_id = k.id
                          WHERE k.vacancy_application_id = c.vacancy_application_id
                            AND k.credit_date = c.credit_date
                            AND k.status <> 'FORFEITED'
                            AND s.statutory_component_id IN (:componentIds)
                            AND s.statutory_component_rate_id NOT IN (:noticeRateIds))
              AND NOT EXISTS (SELECT 1 FROM payroll_correction h
                              WHERE h.statutory_category_version_id = :versionId
                                AND h.vacancy_application_id = c.vacancy_application_id
                                AND h.credit_date = c.credit_date)
            ORDER BY c.vacancy_application_id, c.credit_date
            LIMIT\s""" + PAGE_SIZE;

    private final EntityManager entityManager;

    LateNoticeCandidateDays(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * One page of days, in (assignment, day) order.
     *
     * @param versionId     the late notice
     * @param from          the notice's date (the first day of its range)
     * @param to            the end of its range, exclusive: the date of the category's next live version, or
     *                      {@link #OPEN_END}
     * @param componentIds  every statutory row the notice's category has ever had; empty finds nothing
     * @param noticeRateIds the rate rows of the notice's version; empty finds nothing
     * @param after         the last day of the previous page; {@code null} for the first page
     * @return at most {@value #PAGE_SIZE} days; fewer means the last page
     */
    @SuppressWarnings("unchecked")
    List<CandidateDay> page(UUID versionId, LocalDate from, LocalDate to, Collection<UUID> componentIds,
                            Collection<UUID> noticeRateIds, CandidateDay after) {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (componentIds.isEmpty() || noticeRateIds.isEmpty() || !from.isBefore(to)) {
            return List.of();
        }
        CandidateDay start = after == null ? new CandidateDay(from.minusDays(1), LOWEST_ID) : after;
        List<Object[]> rows = entityManager.createNativeQuery(QUERY)
                .setParameter("fromDate", from)
                .setParameter("toDate", to)
                .setParameter("afterDate", start.date())
                .setParameter("afterId", start.assignmentId())
                .setParameter("componentIds", List.copyOf(componentIds))
                .setParameter("noticeRateIds", List.copyOf(noticeRateIds))
                .setParameter("versionId", versionId)
                .getResultList();
        List<CandidateDay> days = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            days.add(new CandidateDay(toLocalDate(row[1]), toUuid(row[0])));
        }
        return days;
    }

    /** A DATE column as the JDBC driver hands it back (a {@code LocalDate}, or a {@code java.sql.Date}). */
    private static LocalDate toLocalDate(Object value) {
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        throw new IllegalStateException("A credit's day came back as " + (value == null ? "null"
                : value.getClass().getName()));
    }

    /** A uuid column as the JDBC driver hands it back. */
    private static UUID toUuid(Object value) {
        if (value instanceof UUID id) {
            return id;
        }
        if (value == null) {
            throw new IllegalStateException("A credit's assignment came back as null");
        }
        return UUID.fromString(value.toString());
    }

    /** One day of one assignment a notice may owe arrears on. */
    record CandidateDay(LocalDate date, UUID assignmentId) {

        CandidateDay {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(assignmentId, "assignmentId");
        }
    }
}
