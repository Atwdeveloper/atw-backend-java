package in.anytimework.atwbackend.vacancy.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.Immutable;

/**
 * The fixed rules of one {@link VacancyType} (table {@code vacancy_type_rule}, V76; plan §18 AJ-2): today only the
 * {@link PayoutFrequency} every vacancy of the type gets (Salary monthly; Daily, Hourly and Piece Rate daily).
 *
 * <p>Read-only on purpose ({@link Immutable}, no setters, no API): the rules are part of the product, not an admin
 * setting, so a new rule is a new Flyway migration. The vacancy copies its payout frequency from here when it is saved
 * and keeps it from publish on, so a later rule change never touches a published vacancy.</p>
 */
@Getter
@Entity
@Immutable
@Table(name = "vacancy_type_rule")
public class VacancyTypeRule {

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "vacancy_type", length = 20)
    private VacancyType vacancyType;

    @Enumerated(EnumType.STRING)
    @Column(name = "payout_frequency", nullable = false, length = 20)
    private PayoutFrequency payoutFrequency;

    protected VacancyTypeRule() {
        // required by JPA
    }
}
