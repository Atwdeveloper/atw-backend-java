package in.anytimework.atwbackend.vacancy.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;

/**
 * A named, percentage-based cancellation fee policy.
 *
 * <p><strong>Phase 2 scope - schema only.</strong> {@code V45__vacancy.sql} creates this table now for
 * forward FK consistency ({@link VacancyCancellation#getTierId()} references it), but its migration
 * comment is explicit that the real tiering policy - what actually determines which tier applies to a
 * given cancellation (days before start? headcount already filled? something else?) - "is not
 * specified yet and is deliberately NOT guessed [at]" there, and the same caution applies here: this
 * entity only mirrors the minimal common (name + percent + status) shape {@code MinimumWageRate}/
 * {@code PayrollRate} already establish, with no mutator beyond creation (consistent with every other
 * Phase-2-only entity in this module this phase) - confirm the real tiering design before adding
 * {@code activate()}/{@code deactivate()} or any other behavior.</p>
 */
@Getter
@Entity
@Table(name = "vacancy_cancellation_tier")
public class VacancyCancellationTier extends BaseEntity {

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "fee_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal feePercent;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected VacancyCancellationTier() {
        // required by JPA
    }

    public VacancyCancellationTier(String name, BigDecimal feePercent) {
        this.name = name;
        this.feePercent = feePercent;
        this.status = ActiveStatus.ACTIVE;
    }
}
