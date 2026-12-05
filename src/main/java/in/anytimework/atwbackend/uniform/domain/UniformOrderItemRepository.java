package in.anytimework.atwbackend.uniform.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface UniformOrderItemRepository extends JpaRepository<UniformOrderItem, UUID> {

    List<UniformOrderItem> findByOrderId(UUID orderId);

    List<UniformOrderItem> findByOrderIdIn(Collection<UUID> orderIds);

    /**
     * Free units already consumed by this worker within {@code [periodStart, periodEnd)}, keyed by the
     * order's own {@code orderedAt} business timestamp (never the audit {@code createdAt}) - counts
     * QUANTITY, not rows (a single free row can carry quantity &gt; 1), and excludes a {@code cancelledStatus}
     * order's items entirely so cancelling a free order automatically returns its quota - see
     * {@code WorkerUniformEntitlement}'s own Javadoc. {@code coalesce(...,0)} so a worker with zero free
     * orders this period reads back 0, not {@code NULL}.
     */
    @Query("""
            select coalesce(sum(i.quantity), 0) from UniformOrderItem i
            join UniformOrder o on o.id = i.orderId
            where o.workerId = :workerId and i.free = true and o.status <> :cancelledStatus
            and o.orderedAt >= :periodStart and o.orderedAt < :periodEnd
            """)
    long sumFreeUnitsForWorkerBetween(@Param("workerId") UUID workerId, @Param("cancelledStatus") UniformOrderStatus cancelledStatus,
                                      @Param("periodStart") Instant periodStart, @Param("periodEnd") Instant periodEnd);
}
