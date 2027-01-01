package in.anytimework.atwbackend.vacancy.domain;

/**
 * Lifecycle state of a vacancy posting.
 *
 * <pre>
 * DRAFT -&gt; PUBLISHED -&gt; CANCELLED
 *                    -&gt; EXPIRED
 * </pre>
 *
 * No other transitions exist. A {@code DRAFT} vacancy is freely editable and, if abandoned, is hard-deleted outright
 * (nothing can reference it yet). Once {@code PUBLISHED}, a vacancy is never deleted; it leaves that state in one of two
 * ways, and neither can be undone or edited afterwards (the company gets a new vacancy):
 * <ul>
 *   <li>{@code CANCELLED}: an admin cancelled it for the company (payroll redesign step 2h,
 *       {@code VacancyCancellationService}).</li>
 *   <li>{@code EXPIRED}: it ran to its end date. The nightly job marks it once the end date has passed and the last
 *       shift's check-out has closed and payroll has settled every booking, and ends its bookings ({@code VacancyExpiryService}, 2 Jan 2027 hardening,
 *       plan §18 BC-5).</li>
 * </ul>
 * The vacancy list shows {@code DRAFT} and {@code PUBLISHED} by default and the other two as history (BC-4). See
 * {@code vacancy_status_history} for the per-transition audit trail.
 */
public enum VacancyStatus {
    DRAFT,
    PUBLISHED,
    CANCELLED,
    EXPIRED
}
