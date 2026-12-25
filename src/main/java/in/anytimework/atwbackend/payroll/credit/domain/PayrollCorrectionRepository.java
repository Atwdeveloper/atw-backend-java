package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.jpa.repository.JpaRepository;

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
}
