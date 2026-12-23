package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * One period of a vacancy's pay terms (plan §9.3): from {@link #effectiveFrom}, the vacancy is paid by the Pay
 * Structure version {@link #payStructureVersionId} with the values in {@link VacancyPayComponentValue}. Publishing
 * creates the first period (migration V73 backfilled one for each vacancy published before the redesign, and V80
 * moved its start to the vacancy's first day); later periods (Phase 2) are new rows. The application never edits a
 * period, so every column is {@code updatable = false}.
 *
 * <p>{@link #quoteSnapshot} is the cost quote the publish checks used, as JSON text (Jackson writes it in
 * {@code VacancyPayTermsServiceImpl}; Postgres stores JSONB): the cost of one unit and the statutory, settings and
 * minimum-wage values behind it. Rows backfilled by V73 hold {@code {"backfilled": true}}.</p>
 */
@Getter
@Entity
@Table(name = "vacancy_pay_structure")
public class VacancyPayStructure extends BaseEntity {

    @Column(name = "vacancy_id", nullable = false, updatable = false)
    private UUID vacancyId;

    @Column(name = "pay_structure_version_id", nullable = false, updatable = false)
    private UUID payStructureVersionId;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "change_kind", nullable = false, updatable = false, length = 20)
    private VacancyPayChangeKind changeKind;

    @Column(name = "reason", updatable = false, length = 500)
    private String reason;

    @Column(name = "changed_by_admin_id", updatable = false)
    private UUID changedByAdminId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "quote_snapshot", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String quoteSnapshot;

    protected VacancyPayStructure() {
        // required by JPA
    }

    private VacancyPayStructure(UUID vacancyId, UUID payStructureVersionId, LocalDate effectiveFrom,
                                VacancyPayChangeKind changeKind, String reason, UUID changedByAdminId,
                                String quoteSnapshot) {
        this.vacancyId = Objects.requireNonNull(vacancyId, "vacancyId");
        this.payStructureVersionId = Objects.requireNonNull(payStructureVersionId, "payStructureVersionId");
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.changeKind = Objects.requireNonNull(changeKind, "changeKind");
        this.reason = reason;
        this.changedByAdminId = changedByAdminId;
        this.quoteSnapshot = Objects.requireNonNull(quoteSnapshot, "quoteSnapshot");
    }

    /** The first period, created when the vacancy is published ({@code changedByAdminId} may be {@code null}). */
    public static VacancyPayStructure published(UUID vacancyId, UUID payStructureVersionId, LocalDate publishedOn,
                                                UUID changedByAdminId, String quoteSnapshot) {
        return new VacancyPayStructure(vacancyId, payStructureVersionId, publishedOn, VacancyPayChangeKind.PUBLISH,
                null, changedByAdminId, quoteSnapshot);
    }
}
