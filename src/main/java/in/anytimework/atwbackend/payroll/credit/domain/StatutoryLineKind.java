package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * What one statutory line of a credit is ({@link PayrollCreditStatutory}; plan §9.5, §18 AS). Stored as text in
 * {@code payroll_credit_statutory.line_kind}, whose CHECK lists the same values.
 *
 * <ul>
 *   <li>{@link #CALCULATED} - the engine worked it out for this credit: every line of an original credit. Its base and
 *       amount are never negative (a CHECK holds it).</li>
 *   <li>{@link #CORRECTION} - a {@link CreditType#CORRECTION} credit's change on one statutory row: what the row should
 *       be minus what is already posted for it, so either sign. When a monthly wage ceiling cut part of an increase,
 *       the line's note says how much was not deducted and why.</li>
 *   <li>{@link #ARREARS} - an arrears correction's change on one statutory row after a late government notice changed
 *       its rate (plan §18 AS-22, AT-3): the amount the rate change adds, base × (new rate − old rate) ÷ 100 on the
 *       base the day already used, so below zero when a rate goes down. Its base is always 0 (a CHECK holds it): arrears
 *       pay no new wages, so the ECR / ESIC wages and the running totals' bases don't change. The note shows the
 *       working.</li>
 * </ul>
 */
public enum StatutoryLineKind {
    CALCULATED,
    CORRECTION,
    ARREARS
}
