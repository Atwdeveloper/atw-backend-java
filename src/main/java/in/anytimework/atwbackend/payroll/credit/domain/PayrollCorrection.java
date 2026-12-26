package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The header of one posted payroll correction (plan §18 AS; TRD TR-PAY-01, spec §0.4, §9.5): the audit record of a
 * change to one credited day, and the key that makes posting it idempotent.
 *
 * <p><b>Why a header.</b> A saved credit is never changed. Correcting a day writes new {@link CreditType#CORRECTION}
 * credits instead, one for each of the day's credits whose amounts change, each pointing at the credit it corrects
 * ({@link PayrollCredit#getCorrectsCreditId()}) and at this header ({@link PayrollCredit#getPayrollCorrectionId()}).
 * The header records what the credits can't: why the day was corrected, who asked (the maker), who approved (the
 * checker), whether that was the same admin (a self-approval, logged as one), and the fingerprint of the amounts the
 * checker reviewed, and the short text of what changed that attendance wrote (plan §18 AS-61). An attendance header is
 * written even when no credit changes, so every approved correction leaves its trail.</p>
 *
 * <p><b>Two sources</b> ({@link CorrectionSource}). An {@link CorrectionSource#ATTENDANCE} header names the attendance
 * decision that approved the change, its maker and its checker. A {@link CorrectionSource#LATE_NOTICE} header (step
 * 2a-3, plan §18 AS-22, AT-6) posts the arrears of a late government notice on one day: it names the notice (its
 * statutory category version) and no decision, maker or checker, because the system posts it; its reason and change
 * summary say which notice and which rates. The table's shape CHECKs hold both shapes.</p>
 *
 * <p><b>Idempotent.</b> One header per attendance approval (the unique key
 * {@code uq_payroll_correction_attendance_approval}): posting the same approval again finds this header and writes
 * nothing. One arrears header per notice, assignment and day ({@code uq_payroll_correction_late_notice_day}): a re-run
 * of the notice, or two runs at once, post a day only once. These natural keys stand in for a generic Idempotency-Key
 * header, which the codebase doesn't have.</p>
 *
 * <p>Written once, never edited: every column is insert-only.</p>
 */
@Getter
@Entity
@Table(name = "payroll_correction")
public class PayrollCorrection extends BaseEntity {

    /** The longest reason the column holds (VARCHAR(500)). */
    static final int REASON_MAX_LENGTH = 500;
    /** The longest change summary the column holds (VARCHAR(500), V84). */
    static final int CHANGE_SUMMARY_MAX_LENGTH = 500;
    /** A SHA-256 written as 64 lower-case hex digits; the column's CHECK holds the same pattern. */
    private static final Pattern FINGERPRINT = Pattern.compile("^[0-9a-f]{64}$");

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, updatable = false, length = 20)
    private CorrectionSource source;

    /** The attendance decision that approved the change ({@link CorrectionSource#ATTENDANCE}); one header each. */
    @Column(name = "attendance_approval_id", updatable = false)
    private UUID attendanceApprovalId;

    /**
     * The late government notice whose arrears this header posted ({@link CorrectionSource#LATE_NOTICE}, V85): the
     * statutory category version saved with the late-notice option. {@code null} on an attendance header.
     */
    @Column(name = "statutory_category_version_id", updatable = false)
    private UUID statutoryCategoryVersionId;

    /** The assignment whose day was corrected; every correction credit of this header belongs to it. */
    @Column(name = "vacancy_application_id", nullable = false, updatable = false)
    private UUID vacancyApplicationId;

    /** The day worked that was corrected; every correction credit of this header has it as its credit date. */
    @Column(name = "credit_date", nullable = false, updatable = false)
    private LocalDate creditDate;

    /** Why the day was corrected, as the maker wrote it, or which notice the arrears are for (spaces trimmed). */
    @Column(name = "reason", nullable = false, updatable = false, length = REASON_MAX_LENGTH)
    private String reason;

    /** The maker: the admin who asked for the correction; {@code null} on an arrears header (the system posts it). */
    @Column(name = "requested_by_admin_id", updatable = false)
    private UUID requestedByAdminId;

    /** The checker: the admin who approved it; {@code null} on an arrears header (the system posts it). */
    @Column(name = "approved_by_admin_id", updatable = false)
    private UUID approvedByAdminId;

    /** The maker approved it themselves (no second approver existed): maker and checker are the same admin. */
    @Column(name = "self_approved", nullable = false, updatable = false)
    private boolean selfApproved;

    /**
     * SHA-256 (64 lower-case hex digits) of what would be posted, as the checker reviewed it; the posting worked it out
     * again under its locks and found it equal, or it wrote nothing. On an arrears header, the fingerprint of what was
     * posted.
     */
    @Column(name = "fingerprint", nullable = false, updatable = false, length = 64)
    private String fingerprint;

    /**
     * A short text of what changed, as attendance wrote it (plan §18 AS-61), e.g. "Check-out 17:00 → 18:00; overtime
     * 0 → 60 min" (times in IST), or the rates an arrears header posted, e.g. "Arrears: Employee ESIC 0.75% → 1.00%
     * from 01-Apr-2026" (AT-6); the pay slip and the corrections list show it. {@code null} on the headers step 2a-1
     * posted, and when the posting had none.
     */
    @Column(name = "change_summary", updatable = false, length = CHANGE_SUMMARY_MAX_LENGTH)
    private String changeSummary;

    protected PayrollCorrection() {
        // required by JPA
    }

    private PayrollCorrection(CorrectionSource source, UUID attendanceApprovalId, UUID statutoryCategoryVersionId,
                              UUID vacancyApplicationId, LocalDate creditDate, String reason, UUID requestedByAdminId,
                              UUID approvedByAdminId, boolean selfApproved, String fingerprint, String changeSummary) {
        this.source = source;
        this.attendanceApprovalId = attendanceApprovalId;
        this.statutoryCategoryVersionId = statutoryCategoryVersionId;
        this.vacancyApplicationId = vacancyApplicationId;
        this.creditDate = creditDate;
        this.reason = reason;
        this.requestedByAdminId = requestedByAdminId;
        this.approvedByAdminId = approvedByAdminId;
        this.selfApproved = selfApproved;
        this.fingerprint = fingerprint;
        this.changeSummary = changeSummary;
    }

    /**
     * The header of a correction an attendance decision approved ({@link CorrectionSource#ATTENDANCE}). Every value is
     * checked before the header is made, the same rules the table's CHECKs hold, so a bad header fails here with a
     * clear message instead of at the database.
     *
     * @param attendanceApprovalId the attendance decision that approved the change (one header per decision)
     * @param vacancyApplicationId the assignment whose day was corrected
     * @param creditDate           the day worked that was corrected
     * @param reason               why; surrounding spaces are removed, and what is left must not be empty or longer
     *                             than {@value #REASON_MAX_LENGTH} characters
     * @param requestedByAdminId   the maker
     * @param approvedByAdminId    the checker
     * @param selfApproved         whether the maker approved it themselves; then maker and checker must be the same
     * @param fingerprint          SHA-256 of what is posted, as 64 lower-case hex digits
     * @param changeSummary        what changed, as attendance wrote it (plan §18 AS-61); optional: {@code null} or
     *                             blank saves none, surrounding spaces are removed, and what is left must not be longer
     *                             than {@value #CHANGE_SUMMARY_MAX_LENGTH} characters ({@code CorrectionMeta} already
     *                             cuts a longer one)
     * @throws NullPointerException     when the decision, assignment, date or fingerprint is missing (its name is the
     *                                  message)
     * @throws IllegalArgumentException when the reason is missing, blank or too long, the fingerprint isn't 64
     *                                  lower-case hex digits, a self-approval names two different admins, or the change
     *                                  summary is too long
     */
    public static PayrollCorrection forAttendance(UUID attendanceApprovalId, UUID vacancyApplicationId,
                                                  LocalDate creditDate, String reason, UUID requestedByAdminId,
                                                  UUID approvedByAdminId, boolean selfApproved, String fingerprint,
                                                  String changeSummary) {
        Objects.requireNonNull(attendanceApprovalId, "attendanceApprovalId");
        Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        Objects.requireNonNull(creditDate, "creditDate");
        Objects.requireNonNull(fingerprint, "fingerprint");
        String stripped = requireReason(reason);
        requireFingerprint(fingerprint);
        if (selfApproved && !Objects.equals(requestedByAdminId, approvedByAdminId)) {
            throw new IllegalArgumentException("A self-approved correction is asked for and approved by the same "
                    + "admin, not by " + requestedByAdminId + " and " + approvedByAdminId);
        }
        String summary = optionalSummary(changeSummary);
        return new PayrollCorrection(CorrectionSource.ATTENDANCE, attendanceApprovalId, null, vacancyApplicationId,
                creditDate, stripped, requestedByAdminId, approvedByAdminId, selfApproved, fingerprint, summary);
    }

    /** The same header without a change summary (step 2a-1's callers, and a posting that has no text of the change). */
    public static PayrollCorrection forAttendance(UUID attendanceApprovalId, UUID vacancyApplicationId,
                                                  LocalDate creditDate, String reason, UUID requestedByAdminId,
                                                  UUID approvedByAdminId, boolean selfApproved, String fingerprint) {
        return forAttendance(attendanceApprovalId, vacancyApplicationId, creditDate, reason, requestedByAdminId,
                approvedByAdminId, selfApproved, fingerprint, null);
    }

    /**
     * The header of the arrears a late government notice posts on one day ({@link CorrectionSource#LATE_NOTICE}; plan
     * §18 AS-22, AT-6): the system posts it, so it names no attendance decision, no maker and no checker, and is never
     * self-approved. Checked like {@link #forAttendance}, with the rules of the table's late-notice shape CHECK.
     *
     * @param statutoryCategoryVersionId the late notice (one header per notice, assignment and day)
     * @param vacancyApplicationId       the assignment whose day gets the arrears
     * @param creditDate                 the day worked
     * @param reason                     which notice, e.g. "Late government notice (ESIC from 01-Apr-2026): …";
     *                                   surrounding spaces are removed, and what is left must not be empty or longer
     *                                   than {@value #REASON_MAX_LENGTH} characters (the caller cuts a longer one)
     * @param changeSummary              which rates, e.g. "Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026";
     *                                   optional like {@link #forAttendance}'s, at most
     *                                   {@value #CHANGE_SUMMARY_MAX_LENGTH} characters
     * @param fingerprint                SHA-256 of what is posted, as 64 lower-case hex digits
     * @throws NullPointerException     when the notice, assignment, date or fingerprint is missing (its name is the
     *                                  message)
     * @throws IllegalArgumentException when the reason is missing, blank or too long, the fingerprint isn't 64
     *                                  lower-case hex digits, or the change summary is too long
     */
    public static PayrollCorrection forLateNotice(UUID statutoryCategoryVersionId, UUID vacancyApplicationId,
                                                  LocalDate creditDate, String reason, String changeSummary,
                                                  String fingerprint) {
        Objects.requireNonNull(statutoryCategoryVersionId, "statutoryCategoryVersionId");
        Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        Objects.requireNonNull(creditDate, "creditDate");
        Objects.requireNonNull(fingerprint, "fingerprint");
        String stripped = requireReason(reason);
        requireFingerprint(fingerprint);
        String summary = optionalSummary(changeSummary);
        return new PayrollCorrection(CorrectionSource.LATE_NOTICE, null, statutoryCategoryVersionId,
                vacancyApplicationId, creditDate, stripped, null, null, false, fingerprint, summary);
    }

    /** The reason without surrounding spaces; refused when missing, blank or longer than the column. */
    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A correction needs its reason");
        }
        String stripped = reason.strip();
        if (stripped.length() > REASON_MAX_LENGTH) {
            throw new IllegalArgumentException("A correction's reason can't be longer than " + REASON_MAX_LENGTH
                    + " characters (it has " + stripped.length() + ")");
        }
        return stripped;
    }

    /** Refuses a fingerprint that isn't a SHA-256 as 64 lower-case hex digits (the column's CHECK). */
    private static void requireFingerprint(String fingerprint) {
        if (!FINGERPRINT.matcher(fingerprint).matches()) {
            throw new IllegalArgumentException("A correction's fingerprint is a SHA-256 written as 64 lower-case hex "
                    + "digits, not '" + fingerprint + "'");
        }
    }

    /** The change summary without surrounding spaces, {@code null} for none; refused when longer than the column. */
    private static String optionalSummary(String changeSummary) {
        String summary = changeSummary == null || changeSummary.isBlank() ? null : changeSummary.strip();
        if (summary != null && summary.length() > CHANGE_SUMMARY_MAX_LENGTH) {
            throw new IllegalArgumentException("A correction's change summary can't be longer than "
                    + CHANGE_SUMMARY_MAX_LENGTH + " characters (it has " + summary.length() + ")");
        }
        return summary;
    }
}
