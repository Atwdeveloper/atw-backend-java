package in.anytimework.atwbackend.payroll.cancellation.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One booked worker's share of a {@link CancellationCharge} (table {@code cancellation_compensation_share}, V101): the
 * one-day wage × the window's %, to the paisa. Never changed; paid only after the company pays.
 */
@Getter
@Entity
@Table(name = "cancellation_compensation_share")
public class CancellationChargeShare extends BaseEntity {

    @Column(name = "cancellation_compensation_id", nullable = false, updatable = false)
    private UUID chargeId;

    @Column(name = "vacancy_application_id", nullable = false, updatable = false)
    private UUID vacancyApplicationId;

    @Column(name = "worker_id", nullable = false, updatable = false)
    private UUID workerId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    protected CancellationChargeShare() {
    }

    public CancellationChargeShare(UUID chargeId, UUID vacancyApplicationId, UUID workerId, BigDecimal amount) {
        this.chargeId = Objects.requireNonNull(chargeId, "chargeId");
        this.vacancyApplicationId = Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        this.workerId = Objects.requireNonNull(workerId, "workerId");
        this.amount = Objects.requireNonNull(amount, "amount");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("A share is above 0: " + amount);
        }
    }
}
