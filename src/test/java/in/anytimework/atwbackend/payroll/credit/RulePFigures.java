package in.anytimework.atwbackend.payroll.credit;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What rule P (plan §18 AZ-10) makes of one worker's month at one company, worked out here independently in plain SQL
 * from the saved credit lines, so the reports' integration tests check the application's figures against a second
 * implementation rather than against its own output. PostgreSQL's {@code ROUND(x, 2)} rounds half away from zero, which
 * is Java's {@code HALF_UP}.
 *
 * <ul>
 *   <li>gross: the exact gross of the payable credits (PENDING and RELEASED, ROUNDING credits left out), half-up to
 *       the paisa (a wallet row takes the leftover paisa, so the rows add up to it);</li>
 *   <li>each statutory row (component and payer) half-up to the paisa: V98 set every rate row's rule to NONE;</li>
 *   <li>each fund row (component, or adjustment of one work month) and each deduction half-up to the paisa;</li>
 *   <li>net before rounding = gross - worker statutory - funds - deductions; net = up to the rupee (the default
 *       setting), a negative net moving toward zero; round off = net - net before rounding.</li>
 * </ul>
 */
public record RulePFigures(BigDecimal gross, BigDecimal workerStatutory, BigDecimal companyStatutory,
                           BigDecimal toFunds, BigDecimal deductions, BigDecimal netBeforeRounding, BigDecimal roundOff,
                           BigDecimal net, BigDecimal exactNet) {

    private static final String PAYABLE = "c.worker_id = ? AND c.company_id = ? AND c.payroll_month = ? "
            + "AND c.status IN ('PENDING', 'RELEASED') AND c.credit_type <> 'ROUNDING'";

    /** The figures of {@code workerId}'s {@code payrollMonth} (its 1st) at {@code companyId}. */
    public static RulePFigures of(JdbcTemplate jdbc, UUID workerId, UUID companyId, LocalDate payrollMonth) {
        Object[] args = {workerId, companyId, payrollMonth};
        BigDecimal exactGross = one(jdbc, "SELECT COALESCE(SUM(c.gross_amount), 0) FROM payroll_credit c WHERE "
                + PAYABLE, args);
        BigDecimal exactNet = one(jdbc, "SELECT COALESCE(SUM(c.net_amount), 0) FROM payroll_credit c WHERE "
                + PAYABLE, args);
        BigDecimal workerStatutory = sum(jdbc, "SELECT ROUND(SUM(s.amount), 2) FROM payroll_credit_statutory s "
                + "JOIN payroll_credit c ON c.id = s.payroll_credit_id WHERE " + PAYABLE + " AND s.paid_by = 'WORKER' "
                + "GROUP BY s.statutory_component_id", args);
        BigDecimal companyStatutory = sum(jdbc, "SELECT ROUND(SUM(s.amount), 2) FROM payroll_credit_statutory s "
                + "JOIN payroll_credit c ON c.id = s.payroll_credit_id WHERE " + PAYABLE + " AND s.paid_by = 'COMPANY' "
                + "GROUP BY s.statutory_component_id", args);
        BigDecimal toFunds = sum(jdbc, "SELECT ROUND(SUM(e.amount), 2) FROM payroll_credit_earning e "
                + "JOIN payroll_credit c ON c.id = e.payroll_credit_id WHERE " + PAYABLE + " AND e.goes_to = 'FUND' "
                + "GROUP BY e.pay_component_id, CASE WHEN e.pay_component_id IS NULL "
                + "THEN date_trunc('month', CAST(c.credit_date AS timestamp)) END", args);
        BigDecimal deductions = sum(jdbc, "SELECT ROUND(SUM(d.amount), 2) FROM payroll_credit_deduction d "
                + "JOIN payroll_credit c ON c.id = d.payroll_credit_id WHERE " + PAYABLE
                + " GROUP BY d.worker_deduction_id", args);
        BigDecimal gross = exactGross.setScale(2, RoundingMode.HALF_UP);
        BigDecimal netBeforeRounding = gross.subtract(workerStatutory).subtract(toFunds).subtract(deductions);
        BigDecimal net = netBeforeRounding.setScale(0, RoundingMode.CEILING).setScale(2, RoundingMode.UNNECESSARY);
        return new RulePFigures(gross, workerStatutory, companyStatutory, toFunds, deductions, netBeforeRounding,
                net.subtract(netBeforeRounding), net, exactNet);
    }

    private static BigDecimal one(JdbcTemplate jdbc, String sql, Object[] args) {
        return jdbc.queryForObject(sql, BigDecimal.class, args);
    }

    private static BigDecimal sum(JdbcTemplate jdbc, String sql, Object[] args) {
        List<BigDecimal> rows = jdbc.queryForList(sql, BigDecimal.class, args);
        return rows.stream().reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }
}
