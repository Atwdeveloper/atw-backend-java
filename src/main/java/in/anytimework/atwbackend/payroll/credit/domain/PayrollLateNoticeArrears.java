package in.anytimework.atwbackend.payroll.credit.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Where payroll stands with one late government notice (table {@code payroll_late_notice_arrears}, V85; plan §18 AS-22,
 * AT-5, AT-10): whether its arrears are still being worked through ({@link LateNoticeArrearsStatus#PENDING}), done, or
 * not automatic (the notice changes more than rates, with the reasons), when payroll last ran a pass for it and what
 * that pass did.
 *
 * <p><b>Its id is the notice's.</b> The primary key is the late notice's statutory category version id, assigned, not
 * generated: one row per notice. That is why this entity doesn't extend {@code BaseEntity}, whose id is generated on
 * insert; it maps the same audit columns and {@link Version} itself. A row is only ever added by
 * {@link PayrollLateNoticeArrearsRepository#insertIfAbsent} (an {@code INSERT … ON CONFLICT DO NOTHING}, so two passes
 * starting at once add it once), then read with {@code findById} and moved on with {@link #markRun}, {@link #markDone}
 * or {@link #markNotAutomatic}; never create one with {@code new} and {@code save}. The version column makes two
 * passes finishing at once fail one write instead of losing it.</p>
 *
 * <p>{@link LateNoticeArrearsStatus#DONE} and {@link LateNoticeArrearsStatus#NOT_AUTOMATIC} are final: the notice is
 * never run again, so the three transitions are allowed only from PENDING ({@link #isFinished()} tells).</p>
 */
@Getter
@Entity
@Table(name = "payroll_late_notice_arrears")
@EntityListeners(AuditingEntityListener.class)
public class PayrollLateNoticeArrears {

    /** The longest reason and summary the table keeps (VARCHAR(1000)). */
    public static final int TEXT_MAX_LENGTH = 1000;

    /** The late notice: its statutory category version id (assigned, never generated). */
    @Id
    @Column(name = "statutory_category_version_id", nullable = false, updatable = false)
    private UUID statutoryCategoryVersionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private LateNoticeArrearsStatus status;

    /** What the notice changes besides rates; set exactly on {@link LateNoticeArrearsStatus#NOT_AUTOMATIC}. */
    @Column(name = "not_automatic_reason", length = TEXT_MAX_LENGTH)
    private String notAutomaticReason;

    /** When payroll last ran a pass for the notice; {@code null} until the first pass ends. */
    @Column(name = "last_run_at")
    private Instant lastRunAt;

    /** When payroll finished with the notice (DONE or NOT_AUTOMATIC); {@code null} while PENDING. */
    @Column(name = "completed_at")
    private Instant completedAt;

    /** What the last pass did, e.g. "12 day(s) posted (14 credit(s)), 1 line(s) not automatic, 0 failed." */
    @Column(name = "last_summary", length = TEXT_MAX_LENGTH)
    private String lastSummary;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @CreatedBy
    @Column(name = "created_by", updatable = false, length = 100)
    private String createdBy;

    @LastModifiedBy
    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected PayrollLateNoticeArrears() {
        // required by JPA; rows are added by PayrollLateNoticeArrearsRepository#insertIfAbsent
    }

    /** The late notice's statutory category version id (the primary key). */
    public UUID getId() {
        return statutoryCategoryVersionId;
    }

    /** Whether payroll has finished with the notice (DONE or NOT_AUTOMATIC): it is never run again. */
    public boolean isFinished() {
        return status != LateNoticeArrearsStatus.PENDING;
    }

    /**
     * A pass ended with a day that failed (plan §18 AT-10): the notice stays PENDING, so the next night runs it again.
     *
     * @param at      when the pass ended
     * @param summary what it did; cut to {@value #TEXT_MAX_LENGTH} characters (the last one "…") if longer
     * @throws IllegalStateException when the notice is already finished
     */
    public void markRun(Instant at, String summary) {
        requirePending();
        this.lastRunAt = Objects.requireNonNull(at, "at");
        this.lastSummary = fitText(summary);
    }

    /**
     * A full pass finished with no failed day (plan §18 AT-10), or there was nothing to do (a new category's first
     * version, or only names and report fields changed): DONE, never run again.
     *
     * @param at      when the pass ended
     * @param summary what it did; cut to {@value #TEXT_MAX_LENGTH} characters (the last one "…") if longer
     * @throws IllegalStateException when the notice is already finished
     */
    public void markDone(Instant at, String summary) {
        requirePending();
        Objects.requireNonNull(at, "at");
        this.status = LateNoticeArrearsStatus.DONE;
        this.lastRunAt = at;
        this.completedAt = at;
        this.lastSummary = fitText(summary);
    }

    /**
     * The notice changes more than rates against the version it replaced (plan §18 AS-22, AT-10): NOT_AUTOMATIC, never
     * run again; payroll works out no arrears for it. The reason is also the last pass's summary.
     *
     * @param at     when payroll decided it
     * @param reason what the notice changes besides rates; surrounding spaces removed, cut to {@value #TEXT_MAX_LENGTH}
     *               characters (the last one "…") if longer
     * @throws IllegalArgumentException when the reason is missing or blank
     * @throws IllegalStateException    when the notice is already finished
     */
    public void markNotAutomatic(Instant at, String reason) {
        requirePending();
        Objects.requireNonNull(at, "at");
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A late notice that gets no automatic arrears needs its reason");
        }
        this.status = LateNoticeArrearsStatus.NOT_AUTOMATIC;
        this.notAutomaticReason = fitText(reason.strip());
        this.lastRunAt = at;
        this.completedAt = at;
        this.lastSummary = this.notAutomaticReason;
    }

    /**
     * {@code text} as the table keeps it: whole when it fits, else cut to {@value #TEXT_MAX_LENGTH} characters, the
     * last one "…". Null stays null.
     */
    public static String fitText(String text) {
        if (text == null || text.length() <= TEXT_MAX_LENGTH) {
            return text;
        }
        return text.substring(0, TEXT_MAX_LENGTH - 1) + "…";
    }

    private void requirePending() {
        if (isFinished()) {
            throw new IllegalStateException("Payroll already finished with the late notice " + statutoryCategoryVersionId
                    + " (" + status + "); it is never run again.");
        }
    }
}
