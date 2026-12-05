package in.anytimework.atwbackend.payroll.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Sec 9.4: "ECR/ESIC file: one, under ATW's codes - needs each worker's UAN/ESIC number." One row per
 * worker for one company+month - the CORRECT DATA every field names, not a literal upload-ready file in
 * the real EPFO/ESIC portal's exact format (that format is not in the governing spec and must not be
 * guessed - see {@code PayrollCreditService}'s own scope boundary). {@code uanNumber}/{@code esicNumber}
 * null means missing (and already surfaced as a {@code PayrollAnomaly} by the credit engine itself).
 */
public record EcrEsicRowView(
        UUID workerId,
        String workerCode,
        String workerName,
        String uanNumber,
        String esicNumber,
        BigDecimal totalEmployeePf,
        BigDecimal totalEmployerPf,
        BigDecimal totalEmployeeEsic,
        BigDecimal totalEmployerEsic
) {
}
