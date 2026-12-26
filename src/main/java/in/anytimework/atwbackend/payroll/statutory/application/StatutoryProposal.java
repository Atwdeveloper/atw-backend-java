package in.anytimework.atwbackend.payroll.statutory.application;

import java.time.LocalDate;

/**
 * "Change from a date" (plan §4.2): the new version a Super Admin wants, from {@code effectiveFrom}. The snapshot
 * must list EVERY row of the category (switch a row off rather than leaving it out) plus any new rows.
 *
 * @param lateNotice a back-dated change for a late government notice; when it only changes rates, payroll posts
 *                   arrears for credits already made after the save (step 2a-3), anything else is settled by hand
 */
public record StatutoryProposal(LocalDate effectiveFrom, boolean lateNotice, String reason, StatutorySnapshot snapshot) {
}
