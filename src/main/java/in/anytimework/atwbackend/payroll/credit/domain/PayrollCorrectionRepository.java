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
