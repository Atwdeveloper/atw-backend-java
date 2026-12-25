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
 * </ul>
 */
public enum StatutoryLineKind {
    CALCULATED,
    CORRECTION
}
