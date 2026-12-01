package in.anytimework.atwbackend.vacancy.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/**
 * An immutable record of one {@link VacancyStatus} transition - mirrors
 * {@code company.domain.CompanyStatusHistory} field-for-field, including the "who did this" admin
 * snapshot ({@code changedByAdminId}/{@code changedByAdminEmail} - {@code ON DELETE SET NULL} plus an
 * email snapshot, so the history fact survives the admin who made the change later leaving). Never
 * updated after creation. Cascades on delete with its parent {@link Vacancy} (unlike every other
 * {@code vacancy_id} foreign key in this module) - a hard-deleted {@code DRAFT} vacancy's own history
 * row has no reason to survive it, and nothing else ever references this row.
 */
@Getter
@Entity
@Table(name = "vacancy_status_history")
public class VacancyStatusHistory extends BaseEntity {

    @Column(name = "vacancy_id", nullable = false)
    private UUID vacancyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 20)
    private VacancyStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 20)
    private VacancyStatus toStatus;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "changed_by_admin_id")
    private UUID changedByAdminId;

    @Column(name = "changed_by_admin_email", length = 320)
    private String changedByAdminEmail;

    protected VacancyStatusHistory() {
        // required by JPA
    }

    public VacancyStatusHistory(UUID vacancyId, VacancyStatus fromStatus, VacancyStatus toStatus, String reason,
                                UUID changedByAdminId, String changedByAdminEmail) {
        this.vacancyId = vacancyId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.reason = reason;
        this.changedByAdminId = changedByAdminId;
        this.changedByAdminEmail = changedByAdminEmail;
    }
}
