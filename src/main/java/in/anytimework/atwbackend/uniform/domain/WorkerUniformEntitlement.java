package in.anytimework.atwbackend.uniform.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.util.UUID;

/**
 * One row per worker who has ever attempted a uniform order or had their eligibility checked - the
 * pessimistic-lock anchor {@code UniformOrderService} locks (via
 * {@code WorkerUniformEntitlementRepository#findByWorkerIdForUpdate}) to prevent two concurrent
 * order-placement calls for the SAME worker from both reading "quota available" and both granting it. It
 * does NOT serialize different workers against each other. Lazily created on first use, never pre-seeded
 * for every existing worker.
 *
 * <p>{@code firstEligibleAt} is set ONCE, the moment a worker's cumulative distinct worked-PRESENT-days
 * count first reaches the admin-configured {@link UniformSettingType#MIN_DAYS_WORKED_FOR_FIRST_FREE}
 * threshold, and never recomputed or cleared afterward - this is the "unlock" moment itself (requirement
 * #11's push-notification trigger data; only the data is recorded this phase, not real delivery - see the
 * implementation plan). Null until that first crossing.</p>
 *
 * <p>The worker's remaining free-unit quota is deliberately NOT cached on this row - it is always derived
 * on read from {@code uniform_order_item} (see {@code UniformOrderService}), never a separately-stored
 * mutable counter. This sidesteps the "aggregate recomputed from child rows needs more than
 * {@code @Version}" concurrency trap already documented in this codebase, and means cancelling a free
 * order automatically returns its quota with no separate refund bookkeeping.</p>
 */
@Getter
@Entity
@Table(name = "worker_uniform_entitlement")
public class WorkerUniformEntitlement extends BaseEntity {

    @Column(name = "worker_id", nullable = false, unique = true)
    private UUID workerId;

    @Column(name = "first_eligible_at")
    private Instant firstEligibleAt;

    protected WorkerUniformEntitlement() {
        // required by JPA
    }

    public WorkerUniformEntitlement(UUID workerId) {
        this.workerId = workerId;
    }

    public boolean isFirstEligibleSet() {
        return firstEligibleAt != null;
    }

    /** A guarded setter, not a dumb one: see class Javadoc for why this must only ever be set once. */
    public void markFirstEligible(Instant at) {
        if (this.firstEligibleAt == null) {
            this.firstEligibleAt = at;
        }
    }
}
