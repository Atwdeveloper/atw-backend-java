package in.anytimework.atwbackend.payroll.statutory.application;

import java.time.LocalDate;

/**
 * "Change from a date" (plan §4.2): the new version a Super Admin wants, from {@code effectiveFrom}. The snapshot
 * must list EVERY row of the category (switch a row off rather than leaving it out) plus any new rows.
 *
 * @param lateNotice a back-dated change for a late government notice; arrears for it come in Phase 2
 */
public record StatutoryProposal(LocalDate effectiveFrom, boolean lateNotice, String reason, StatutorySnapshot snapshot) {
}
