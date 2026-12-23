package in.anytimework.atwbackend.vacancy.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One value the company picked on the vacancy form for a Benefit or Extra Pay component of the vacancy type's Pay
 * Structure (step 1e, plan §12 {@code payValues}): a row of {@code vacancy_pay_value}. {@code payComponentId} is a
 * plain UUID into payroll, checked through payroll's {@code VacancyPayTermsService} when the vacancy is saved and
 * again at publish; payroll then locks the complete set of values in its own tables.
 *
 * <p>Equality covers every field (the value compared without trailing zeros), so Hibernate sees a changed value as a
 * changed row; the service never puts two picks for one component in a vacancy.</p>
 */
@Embeddable
public class VacancyPayChoice {

    @Column(name = "pay_component_id", nullable = false)
    private UUID payComponentId;

    @Column(name = "value", nullable = false, precision = 14, scale = 4)
    private BigDecimal value;

    /** Overtime Pay only: overtime starts after this many hours past the shift; {@code null} = the default. */
    @Column(name = "starts_after_hours")
    private Integer startsAfterHours;

    protected VacancyPayChoice() {
        // required by JPA
    }

    public VacancyPayChoice(UUID payComponentId, BigDecimal value, Integer startsAfterHours) {
        this.payComponentId = Objects.requireNonNull(payComponentId, "payComponentId");
        this.value = Objects.requireNonNull(value, "value");
        this.startsAfterHours = startsAfterHours;
    }

    public UUID getPayComponentId() {
        return payComponentId;
    }

    public BigDecimal getValue() {
        return value;
    }

    public Integer getStartsAfterHours() {
        return startsAfterHours;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof VacancyPayChoice other)) {
            return false;
        }
        return Objects.equals(payComponentId, other.payComponentId)
                && (value == null ? other.value == null
                    : other.value != null && value.compareTo(other.value) == 0)
                && Objects.equals(startsAfterHours, other.startsAfterHours);
    }

    @Override
    public int hashCode() {
        return Objects.hash(payComponentId, value == null ? null : value.stripTrailingZeros(), startsAfterHours);
    }
}
