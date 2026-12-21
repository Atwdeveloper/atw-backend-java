package in.anytimework.atwbackend.vacancy.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * Pure configuration data for the FRONTEND: for one ({@link VacancyType}, {@link VacancyTypeFieldKey})
 * pair, whether that field should be shown on the create/edit form ({@code visible}) and what value to
 * pre-fill when it is hidden ({@code defaultValue}). The backend never enforces this as a validation
 * rule - a hidden field's submitted value is still accepted; only its default is served back to the
 * frontend when hidden.
 *
 * <p>Every (vacancyType, fieldKey) pair always has exactly one row - all 4 types x 5 keys (20 rows: {@code V45}
 * seeded 7 keys, {@code V51} added {@code LUNCH_TERMS}, {@code V73} deleted the 3 pay keys)
 * are seeded by {@code V45__vacancy.sql}, each starting {@code visible = true}/
 * {@code defaultValue = null}. There is no delete endpoint and no concept of an inactive/historical
 * version here (unlike {@code MinimumWageRate}/{@code PayrollRate}): a row is upserted in place via
 * {@link #update}, never superseded - a plain {@code UNIQUE(vacancy_type, field_key)}, not a partial
 * index.</p>
 */
@Getter
@Entity
@Table(name = "vacancy_type_field_config")
public class VacancyTypeFieldConfig extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "vacancy_type", nullable = false, length = 20)
    private VacancyType vacancyType;

    @Enumerated(EnumType.STRING)
    @Column(name = "field_key", nullable = false, length = 30)
    private VacancyTypeFieldKey fieldKey;

    @Column(name = "visible", nullable = false)
    private boolean visible;

    @Column(name = "default_value", length = 255)
    private String defaultValue;

    protected VacancyTypeFieldConfig() {
        // required by JPA
    }

    public VacancyTypeFieldConfig(VacancyType vacancyType, VacancyTypeFieldKey fieldKey, boolean visible, String defaultValue) {
        this.vacancyType = vacancyType;
        this.fieldKey = fieldKey;
        this.visible = visible;
        this.defaultValue = defaultValue;
    }

    /** Every (vacancyType, fieldKey) pair always has exactly one row - see class Javadoc - so this is always an in-place update, never an insert. */
    public void update(boolean visible, String defaultValue) {
        this.visible = visible;
        this.defaultValue = defaultValue;
    }
}
