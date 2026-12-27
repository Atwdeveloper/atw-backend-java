package in.anytimework.atwbackend.payroll.changenotice.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * One email notice about a payroll change to the owners of the companies whose vacancies it affects (table
 * {@code payroll_change_notice}, V88; payroll redesign step 2d): a statutory version, a Payroll Settings row, a minimum
 * wage rate or a vacancy pay terms change (step 2e, V89) ({@link #getSourceKind()} and {@link #getSourceId()}), and
 * which notice it is ({@link ChangeNoticeKind}:
 * when the change was saved, a reminder before it starts, or its withdrawal). The companies told are its
 * {@link PayrollChangeNoticeRecipient} rows.
 *
 * <p>A row is only ever added by {@link PayrollChangeNoticeRepository#insertIfAbsent} (an
 * {@code INSERT … ON CONFLICT DO NOTHING} on the one-notice-per-change-and-kind key, so two runs starting at once add it
 * once), then read and moved on with {@link #markRun} or {@link #markDone}; never create one with {@code new} and
 * {@code save}. What it is about (source, kind, date, late notice, title) is written once.</p>
 *
 * <p>{@link ChangeNoticeStatus#DONE} is final: a done notice never goes out again, so both transitions are allowed only
 * while PENDING.</p>
 */
@Getter
@Entity
@Table(name = "payroll_change_notice")
public class PayrollChangeNotice extends BaseEntity {

    /** The longest title the table keeps (VARCHAR(200)). */
    public static final int TITLE_MAX_LENGTH = 200;

    /** The longest summary the table keeps (VARCHAR(500)). */
    public static final int SUMMARY_MAX_LENGTH = 500;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_kind", nullable = false, updatable = false, length = 30)
    private ChangeSourceKind sourceKind;

    /** The changed row, in the table {@link #sourceKind} names (no foreign key: the notice is kept as history). */
    @Column(name = "source_id", nullable = false, updatable = false)
    private UUID sourceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "notice_kind", nullable = false, updatable = false, length = 20)
    private ChangeNoticeKind noticeKind;

    /** The date the change starts (or was due to start). */
    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    /** Whether the change was saved as a late government notice (its date had already started): never reminded. */
    @Column(name = "late_notice", nullable = false, updatable = false)
    private boolean lateNotice;

    /** What the change is, in a few words, e.g. "Statutory change: ESIC". */
    @Column(name = "title", nullable = false, updatable = false, length = TITLE_MAX_LENGTH)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ChangeNoticeStatus status;

    /** How many companies were emailed: the notice's recipient rows. */
    @Column(name = "companies_notified", nullable = false)
    private int companiesNotified;

    /** What the last run did, e.g. "Queued 4 emails; 1 affected company has no active owner to email." */
    @Column(name = "last_summary", length = SUMMARY_MAX_LENGTH)
    private String lastSummary;

    /** When the notice went out; {@code null} while PENDING. */
    @Column(name = "completed_at")
    private Instant completedAt;

    protected PayrollChangeNotice() {
        // required by JPA; rows are added by PayrollChangeNoticeRepository#insertIfAbsent
    }

    /** Whether the notice has gone out: it never goes out again. */
    public boolean isDone() {
        return status == ChangeNoticeStatus.DONE;
    }

    /**
     * A run ended with a company that failed: the notice stays PENDING, so it is run again (the companies already told
     * are skipped: their recipient rows exist).
     *
     * @param companiesNotified the notice's recipient rows so far
     * @param summary           what the run did; cut to {@value #SUMMARY_MAX_LENGTH} characters (the last one "…")
     * @throws IllegalStateException when the notice has already gone out
     */
    public void markRun(int companiesNotified, String summary) {
        requirePending();
        this.companiesNotified = requireCount(companiesNotified);
        this.lastSummary = fitSummary(summary);
    }

    /**
     * Every affected company was handled (or there was none, or the change was cancelled before its notice went out):
     * DONE, never sent again.
     *
     * @param at                when it went out
     * @param companiesNotified the notice's recipient rows
     * @param summary           what the run did; cut to {@value #SUMMARY_MAX_LENGTH} characters (the last one "…")
     * @throws IllegalStateException when the notice has already gone out
     */
    public void markDone(Instant at, int companiesNotified, String summary) {
        requirePending();
        this.completedAt = Objects.requireNonNull(at, "at");
        this.status = ChangeNoticeStatus.DONE;
        this.companiesNotified = requireCount(companiesNotified);
        this.lastSummary = fitSummary(summary);
    }

    /** {@code title} as the table keeps it: whole when it fits, else cut to {@value #TITLE_MAX_LENGTH} characters. */
    public static String fitTitle(String title) {
        return fit(title, TITLE_MAX_LENGTH);
    }

    /** {@code summary} as the table keeps it: whole when it fits, else cut to {@value #SUMMARY_MAX_LENGTH} characters. */
    public static String fitSummary(String summary) {
        return fit(summary, SUMMARY_MAX_LENGTH);
    }

    private static String fit(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength - 1) + "…";
    }

    private static int requireCount(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("companiesNotified must not be negative: " + count);
        }
        return count;
    }

    private void requirePending() {
        if (isDone()) {
            throw new IllegalStateException("The " + noticeKind + " notice " + getId() + " has already gone out.");
        }
    }
}
