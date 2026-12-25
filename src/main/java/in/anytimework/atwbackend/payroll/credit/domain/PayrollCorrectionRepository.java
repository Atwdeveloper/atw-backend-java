package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The correction headers ({@link PayrollCorrection}, plan §18 AS). A header is written once, under the corrected
 * assignment's advisory lock ({@link PayrollCreditRepository#lockAssignment}), together with its correction credits.
 */
public interface PayrollCorrectionRepository extends JpaRepository<PayrollCorrection, UUID> {

    /**
     * The header posted for an attendance decision; empty while that decision hasn't been posted. Read under the
     * assignment lock, it is how a repeated posting of the same approval sees that it already happened and writes
     * nothing. Served by the unique key {@code uq_payroll_correction_attendance_approval}.
     */
    Optional<PayrollCorrection> findByAttendanceApprovalId(UUID attendanceApprovalId);

    /**
     * The headers posted for these attendance decisions, in one query (plan §18 AS-58: the posted correction read back
     * for a retried approve and the approvals queue); a decision not posted yet has none. Served by the unique key
     * {@code uq_payroll_correction_attendance_approval}.
     */
    List<PayrollCorrection> findByAttendanceApprovalIdIn(Collection<UUID> attendanceApprovalIds);

    /**
     * Whether a late notice's arrears were already posted on one assignment's day (plan §18 AT-6): one arrears header
     * per notice, assignment and day. Read under the assignment lock, it is how a re-run of the notice, or a second run
     * at the same moment, sees the day is done and writes nothing. Served by the unique key
     * {@code uq_payroll_correction_late_notice_day} (V85).
     */
    boolean existsByStatutoryCategoryVersionIdAndVacancyApplicationIdAndCreditDate(UUID statutoryCategoryVersionId,
                                                                                  UUID vacancyApplicationId,
                                                                                  LocalDate creditDate);

    /**
     * What payroll posted for each of these late notices (the late-notices list, plan §18 AT-10), in one query for any
     * number of notices: the days posted (arrears headers) and, over their CORRECTION credits that aren't FORFEITED (a
     * failed trial's arrears are never paid), how many there are and their worker and company statutory totals (the
     * exact 6-decimal sums, 0 when none). A notice nothing was posted for has no row. Served by
     * {@code uq_payroll_correction_late_notice_day} (the notice first) and V83's partial
     * {@code uq_payroll_credit_correction_original} ({@code payroll_correction_id} first). Never pass an empty
     * collection.
     */
    @Query(value = """
            SELECT h.statutory_category_version_id AS statutoryCategoryVersionId,
                   COUNT(DISTINCT h.id) AS daysPosted,
                   COUNT(c.id) AS creditsPosted,
                   CAST(COALESCE(SUM(c.worker_statutory_total), 0) AS numeric(16, 6)) AS workerStatutoryTotal,
                   CAST(COALESCE(SUM(c.company_statutory_total), 0) AS numeric(16, 6)) AS companyStatutoryTotal
            FROM payroll_correction h
            LEFT JOIN payroll_credit c ON c.payroll_correction_id = h.id AND c.credit_type = 'CORRECTION'
                                      AND c.status <> 'FORFEITED'
            WHERE h.source = 'LATE_NOTICE' AND h.statutory_category_version_id IN (:versionIds)
            GROUP BY h.statutory_category_version_id
            """, nativeQuery = true)
    List<LateNoticePostedTotals> sumPostedByLateNotice(@Param("versionIds") Collection<UUID> versionIds);

    /** What was posted for one late notice ({@link #sumPostedByLateNotice}). Filled from the column aliases. */
    interface LateNoticePostedTotals {

        UUID getStatutoryCategoryVersionId();

        /** The days the notice's arrears were posted on: its arrears headers. */
        Long getDaysPosted();

        /** The notice's arrears credits that aren't FORFEITED. */
        Long getCreditsPosted();

        /** Their worker statutory change, either sign, at the stored scale (6); 0 when none. */
        BigDecimal getWorkerStatutoryTotal();

        /** Their company statutory change, either sign, at the stored scale (6); 0 when none. */
        BigDecimal getCompanyStatutoryTotal();
    }

    /**
     * The CORRECTION credits posted under these headers, each with the type of the credit it corrects, in one query for
     * any number of headers (the original is joined, never read one by one): by header, then payroll month, then the
     * order they were saved in. Served by V83's partial {@code uq_payroll_credit_correction_original}
     * ({@code payroll_correction_id} first).
     */
    @Query(value = """
            SELECT c.id AS creditId, c.payroll_correction_id AS payrollCorrectionId,
                   c.corrects_credit_id AS correctsCreditId, o.credit_type AS correctedCreditType,
                   c.payroll_month AS payrollMonth, c.status AS status, c.release_kind AS releaseKind,
                   c.gross_amount AS grossAmount, c.net_amount AS netAmount
            FROM payroll_credit c
            JOIN payroll_credit o ON o.id = c.corrects_credit_id
            WHERE c.payroll_correction_id IN (:payrollCorrectionIds) AND c.credit_type = 'CORRECTION'
            ORDER BY c.payroll_correction_id, c.payroll_month, c.created_at, c.id
            """, nativeQuery = true)
    List<PostedCreditRow> findPostedCredits(@Param("payrollCorrectionIds") Collection<UUID> payrollCorrectionIds);

    /** One CORRECTION credit of a header ({@link #findPostedCredits}). Spring Data fills it from the column aliases. */
    interface PostedCreditRow {

        UUID getCreditId();

        UUID getPayrollCorrectionId();

        /** The credit it corrects. */
        UUID getCorrectsCreditId();

        /** The type of the credit it corrects ({@link CreditType} name). */
        String getCorrectedCreditType();

        /** The month it is paid in, as its 1st day. */
        LocalDate getPayrollMonth();

        /** Its money state ({@link PayrollCreditStatus} name). */
        String getStatus();

        /** How it was released ({@link ReleaseKind} name); {@code null} until it is. */
        String getReleaseKind();

        /** Its gross change, either sign, at the stored scale (6). */
        BigDecimal getGrossAmount();

        /** Its net change, either sign, at the stored scale (6). */
        BigDecimal getNetAmount();
    }
}
