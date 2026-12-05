package in.anytimework.atwbackend.uniform.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One line of a {@link UniformOrder}. {@code itemNameSnapshot}/{@code dressTypeNameSnapshot}/
 * {@code unitPriceSnapshot} are captured at order time and never updated afterward - financial/audit
 * history must survive a later catalog rename or reprice (CLAUDE.md Section 5). {@code unitPriceSnapshot}
 * is always the catalog's real per-unit price, even on a free row - only {@code lineTotal} (what this
 * line actually added to the order's {@code totalAmount}) is zero when {@code free}.
 *
 * <p>{@code free} is never ambiguous: a single admin-REQUESTED line that only partially fits the worker's
 * remaining free quota is split into TWO persisted rows by {@code UniformOrderService#placeOrder} (one
 * {@code free=true} row for the covered quantity, one {@code free=false} row for the rest) - this row's
 * own {@code quantity} is always entirely one or the other.</p>
 */
@Getter
@Entity
@Table(name = "uniform_order_item")
public class UniformOrderItem extends BaseEntity {

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "uniform_item_id", nullable = false)
    private UUID uniformItemId;

    @Column(name = "item_name_snapshot", nullable = false, length = 150)
    private String itemNameSnapshot;

    @Column(name = "dress_type_name_snapshot", nullable = false, length = 100)
    private String dressTypeNameSnapshot;

    @Column(name = "size", nullable = false, length = 30)
    private String size;

    @Column(name = "quantity", nullable = false)
    private Integer quantity;

    @Column(name = "is_free", nullable = false)
    private boolean free;

    @Column(name = "unit_price_snapshot", nullable = false, precision = 10, scale = 2)
    private BigDecimal unitPriceSnapshot;

    @Column(name = "line_total", nullable = false, precision = 10, scale = 2)
    private BigDecimal lineTotal;

    protected UniformOrderItem() {
        // required by JPA
    }

    public UniformOrderItem(UUID orderId, UUID uniformItemId, String itemNameSnapshot, String dressTypeNameSnapshot,
                            String size, Integer quantity, boolean free, BigDecimal unitPriceSnapshot, BigDecimal lineTotal) {
        this.orderId = orderId;
        this.uniformItemId = uniformItemId;
        this.itemNameSnapshot = itemNameSnapshot;
        this.dressTypeNameSnapshot = dressTypeNameSnapshot;
        this.size = size;
        this.quantity = quantity;
        this.free = free;
        this.unitPriceSnapshot = unitPriceSnapshot;
        this.lineTotal = lineTotal;
    }
}
