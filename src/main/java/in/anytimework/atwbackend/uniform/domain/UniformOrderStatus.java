package in.anytimework.atwbackend.uniform.domain;

/**
 * Lifecycle state of a {@link UniformOrder} - requirement #5.
 *
 * <pre>
 * ORDERED -&gt; APPROVED -&gt; DISPATCHED -&gt; RECEIVED
 *         -&gt; CANCELLED
 *                    -&gt; CANCELLED
 * </pre>
 *
 * Cancellation is allowed only from {@code ORDERED} or {@code APPROVED} - never after {@code DISPATCHED}
 * (physical shipping has started by then; a real "return" flow is out of scope this phase) or from the
 * terminal {@code RECEIVED}. See {@code UniformOrderService} for the one inline guard-clause method per
 * transition - this codebase deliberately has no generic state-machine framework (same convention as
 * {@code vacancy.domain.VacancyStatus}/{@code Vacancy#publish}).
 */
public enum UniformOrderStatus {
    ORDERED,
    APPROVED,
    DISPATCHED,
    RECEIVED,
    CANCELLED
}
