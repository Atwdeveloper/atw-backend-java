package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One value in force in one period of a vacancy's pay terms (plan §9.3): the company's pick, or the Pay Structure's
 * default or fixed value, for one Benefit or Extra Pay component. Every active component with a value gets a row, so
 * the period is a complete snapshot. {@link #startsAfterHours} is set only for Overtime Pay. Never edited.
 */
@Getter
@Entity
@Table(name = "vacancy_pay_component_value")
public class VacancyPayComponentValue extends BaseEntity {

    @Column(name = "vacancy_pay_structure_id", nullable = false, updatable = false)
    private UUID vacancyPayStructureId;

    @Column(name = "pay_component_id", nullable = false, updatable = false)
    private UUID payComponentId;

    @Column(name = "value", nullable = false, updatable = false, precision = 14, scale = 4)
    private BigDecimal value;

    @Column(name = "starts_after_hours", updatable = false)
    private Integer startsAfterHours;

    protected VacancyPayComponentValue() {
        // required by JPA
    }

    public VacancyPayComponentValue(UUID vacancyPayStructureId, UUID payComponentId, BigDecimal value,
                                    Integer startsAfterHours) {
        this.vacancyPayStructureId = Objects.requireNonNull(vacancyPayStructureId, "vacancyPayStructureId");
        this.payComponentId = Objects.requireNonNull(payComponentId, "payComponentId");
        this.value = Objects.requireNonNull(value, "value");
        this.startsAfterHours = startsAfterHours;
    }
}
