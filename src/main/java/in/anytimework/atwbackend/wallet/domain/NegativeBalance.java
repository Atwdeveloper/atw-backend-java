package in.anytimework.atwbackend.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A worker whose wallet Available is below zero ({@code wallet_negative_balance}, V100; wallet v1, slice 3). One row
 * per worker while below zero. Derived data: the balance itself is always read live, and the row goes away by itself
 * once the balance is back to zero or more.
 *
 * <p>Read-only here ({@link Immutable}): every write is a native statement of {@link NegativeBalanceRepository}, made
 * under the worker's wallet lock, because payroll postings report workers from inside their own transaction and must
 * not have their persistence context touched.</p>
 */
@Getter
@Entity
@Immutable
@Table(name = "wallet_negative_balance")
public class NegativeBalance {

    @Id
    @Column(name = "worker_id", nullable = false, updatable = false)
    private UUID workerId;

    @Column(name = "first_seen_at", nullable = false, updatable = false)
    private Instant firstSeenAt;

    @Column(name = "last_balance", nullable = false, precision = 14, scale = 2)
    private BigDecimal lastBalance;

    @Column(name = "last_source", nullable = false, length = 40)
    private String lastSource;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected NegativeBalance() {
        // required by JPA
    }
}
