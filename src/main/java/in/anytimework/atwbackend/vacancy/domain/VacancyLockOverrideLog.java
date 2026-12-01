package in.anytimework.atwbackend.vacancy.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/**
 * An audit trail row for the (not-yet-built) ability for a sufficiently-permissioned admin to
 * deliberately override one of {@link Vacancy}'s field-locking rules. {@code fieldName} is free text
 * (e.g. {@code "payRate"}), not an enum - it names whichever of {@link Vacancy}'s locked fields was
 * overridden, and the locked-field set is defined in code (the tiers documented on {@link Vacancy}),
 * not in the database. {@code reason} is {@code NOT NULL} - an override with no recorded justification
 * would defeat its own audit purpose, so this one field is a structural requirement, not a guessed
 * business rule (see {@code V45__vacancy.sql}'s own comment).
 *
 * <p><strong>Phase 2 scope - schema only.</strong> No override capability exists yet (nothing in
 * Phase 1 can bypass a lock rule); this entity has only the constructor needed to represent a
 * completed override faithfully, same as {@link VacancyStatusHistory} (an immutable audit record, no
 * mutator beyond creation).</p>
 */
@Getter
@Entity
@Table(name = "vacancy_lock_override_log")
public class VacancyLockOverrideLog extends BaseEntity {

    @Column(name = "vacancy_id", nullable = false)
    private UUID vacancyId;

    @Column(name = "field_name", nullable = false, length = 100)
    private String fieldName;

    @Column(name = "old_value", length = 500)
    private String oldValue;

    @Column(name = "new_value", length = 500)
    private String newValue;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    @Column(name = "overridden_by_admin_id")
    private UUID overriddenByAdminId;

    protected VacancyLockOverrideLog() {
        // required by JPA
    }

    public VacancyLockOverrideLog(UUID vacancyId, String fieldName, String oldValue, String newValue,
                                  String reason, UUID overriddenByAdminId) {
        this.vacancyId = vacancyId;
        this.fieldName = fieldName;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.reason = reason;
        this.overriddenByAdminId = overriddenByAdminId;
    }
}
