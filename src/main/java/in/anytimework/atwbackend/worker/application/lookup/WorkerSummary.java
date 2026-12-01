package in.anytimework.atwbackend.worker.application.lookup;

import in.anytimework.atwbackend.worker.domain.WorkerStatus;

import java.util.UUID;

/**
 * Minimal, cross-module-safe view of a worker. {@code fullName} is pre-composed from
 * first/middle/last name here, using the exact same convention {@code WorkerDisplayLookupAdapter}
 * already uses for the faceauth module (first + last, with middle inserted only when present and
 * non-blank) - a consumer of this record never needs its own copy of that composition rule.
 *
 * <p>{@code status} is the real {@link WorkerStatus} re-exported as-is, not excluded the way
 * {@code CompanySummary} deliberately excludes {@code CompanyStatus} (see that record's own Javadoc):
 * unlike a company, a worker consumer (e.g. a future attendance/payroll module distinguishing an
 * unannounced absence from a BLACKLISTED/SUSPENDED worker, or applying auto-exit/removal rules) has a
 * genuine, anticipated need for the specific status value, not just an active/not-active gate. A
 * caller that only needs that gate should still prefer {@link WorkerLookupService#isActive} over
 * comparing this field to {@code WorkerStatus.ACTIVE} itself, for the same "not found and not active
 * read the same" reasoning that method's own Javadoc explains.</p>
 */
public record WorkerSummary(UUID id, String workerCode, String fullName, WorkerStatus status) {
}
