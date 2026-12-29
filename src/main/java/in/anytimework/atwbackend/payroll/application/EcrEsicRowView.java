package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * One worker's row of the spec §9.4 ECR / ESIC file data ("one, under ATW's codes - needs each worker's UAN/ESIC
 * number") for one company and month: the worker's EPF and ESIC statutory lines on payable credits, summed per report
 * field (design §20.4). The correct data each field needs, not an upload-ready file in the EPFO / ESIC portal format
 * (that format is not in the spec and is not guessed; Phase 2).
 *
 * @param uanNumber  empty when no UAN is on file (payroll also raises a MISSING_UAN worklist item)
 * @param esicNumber empty when no ESIC number is on file (payroll also raises a MISSING_ESIC worklist item)
 * @param fields     one per (category, report field, payer), EPF first then ESIC
 * @param figuresStatus where the amounts come from (step 2c, plan §18 AZ-13, AZ-14): PROVISIONAL or FINAL (the
 *                   rounded statutory rows of rule P), or CLOSED_BEFORE_ROUNDING (each total rounded up, as before)
 */
public record EcrEsicRowView(
        UUID workerId,
        String workerCode,
        String workerName,
        String uanNumber,
        String esicNumber,
        List<Field> fields,
        MonthFiguresStatus figuresStatus
) {

    /**
     * One report field's month totals: the wages half-up to the paisa and the amount the sum of the rounded statutory
     * rows with this report field (rule P); both rounded up to the paisa in a month closed before step 2c.
     *
     * @param reportField where the amount goes in the file, e.g. {@code ECR: employee share}, {@code ESIC file: IP
     *                    share} (the rate row's report field)
     * @param wages       the wages the rate was applied to (the lines' bases added up)
     * @param amount      the contribution (the lines' amounts added up)
     */
    public record Field(String reportField, String categoryCode, PaidBy paidBy, BigDecimal wages, BigDecimal amount) {
    }
}
