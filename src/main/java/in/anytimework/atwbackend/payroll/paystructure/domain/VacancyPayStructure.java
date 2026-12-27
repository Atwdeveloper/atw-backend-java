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
 * One period of a vacancy's pay terms (plan §9.3): from {@link #effectiveFrom} until the next period starts, the
 * vacancy is paid by the Pay Structure version {@link #payStructureVersionId} with the values in
 * {@link VacancyPayComponentValue}. Publishing creates the first period ({@link VacancyPayChangeKind#PUBLISH};
 * migration V73 backfilled one for each vacancy published before the redesign, and V80 moved its start to the
 * vacancy's first day). Since payroll redesign step 2e a Super Admin adds later periods: a move to a newer version
 * ({@link VacancyPayChangeKind#MOVE}) or a lock break ({@link VacancyPayChangeKind#LOCK_BREAK}), each from a later date
 * and naming the {@link VacancyPayChange} that added it ({@link #vacancyPayChangeId}; a PUBLISH period names none, the
 * table's CHECK {@code chk_vacancy_pay_structure_change_link}, V89).
 *
 * <p>The application never edits a period, so every column is {@code updatable = false}: a change is always a new
 * period, and the days before it keep their terms. The only period ever removed is one of a cancelled change: a Super
 * Admin cancels a change before its date, so its periods were never used for pay, and they are deleted
 * ({@link VacancyPayStructureRepository#deleteByVacancyPayChangeId}).</p>
 *
 * <p>{@link #quoteSnapshot} is the cost quote the checks used, as JSON text (Jackson writes it, in
 * {@code VacancyPayTermsServiceImpl} for a publish and in {@code VacancyPayChangeWriter} for a change; Postgres stores
 * JSONB): the cost of one unit and the statutory, settings and minimum-wage values behind it. Rows backfilled by V73
 * hold {@code {"backfilled": true}}.</p>
 */
@Getter
@Entity
@Table(name = "vacancy_pay_structure")
public class VacancyPayStructure extends BaseEntity {

    /** The longest reason the column keeps (VARCHAR(500)). */
    static final int REASON_MAX_LENGTH = 500;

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

    /**
     * The {@link VacancyPayChange} that added this period (a MOVE or LOCK_BREAK, payroll redesign step 2e, V89);
     * {@code null} for the PUBLISH period.
     */
    @Column(name = "vacancy_pay_change_id", updatable = false)
    private UUID vacancyPayChangeId;

    protected VacancyPayStructure() {
        // required by JPA
    }

    private VacancyPayStructure(UUID vacancyId, UUID payStructureVersionId, LocalDate effectiveFrom,
                                VacancyPayChangeKind changeKind, String reason, UUID changedByAdminId,
                                String quoteSnapshot, UUID vacancyPayChangeId) {
        this.vacancyId = Objects.requireNonNull(vacancyId, "vacancyId");
        this.payStructureVersionId = Objects.requireNonNull(payStructureVersionId, "payStructureVersionId");
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.changeKind = Objects.requireNonNull(changeKind, "changeKind");
        this.reason = reason;
        this.changedByAdminId = changedByAdminId;
        this.quoteSnapshot = Objects.requireNonNull(quoteSnapshot, "quoteSnapshot");
        this.vacancyPayChangeId = vacancyPayChangeId;
    }

    /** The first period, created when the vacancy is published ({@code changedByAdminId} may be {@code null}). */
    public static VacancyPayStructure published(UUID vacancyId, UUID payStructureVersionId, LocalDate publishedOn,
                                                UUID changedByAdminId, String quoteSnapshot) {
        return new VacancyPayStructure(vacancyId, payStructureVersionId, publishedOn, VacancyPayChangeKind.PUBLISH,
                null, changedByAdminId, quoteSnapshot, null);
    }

    /**
     * A later period, added by a Super Admin's pay terms change (payroll redesign step 2e): a move to a newer version
     * or a lock break, from {@code effectiveFrom}, naming the change that added it. The values in force are saved with
     * it as {@link VacancyPayComponentValue} rows, like a publish's.
     *
     * @param changeKind         MOVE or LOCK_BREAK
     * @param reason             why (required, like the table's CHECK); stored without surrounding spaces
     * @param changedByAdminId   the Super Admin who saved the change (may be {@code null}, like the column)
     * @param quoteSnapshot      the cost quote of the new terms on {@code effectiveFrom}, as JSON text
     * @param vacancyPayChangeId the {@link VacancyPayChange} that adds this period
     * @throws NullPointerException     when the vacancy, version, date or quote is missing (its name is the message)
     * @throws IllegalArgumentException when the kind isn't MOVE or LOCK_BREAK, the reason is missing, blank or longer
     *                                  than {@value #REASON_MAX_LENGTH} characters, or the change is missing
     */
    public static VacancyPayStructure changed(UUID vacancyId, UUID payStructureVersionId, LocalDate effectiveFrom,
                                              VacancyPayChangeKind changeKind, String reason, UUID changedByAdminId,
                                              String quoteSnapshot, UUID vacancyPayChangeId) {
        if (changeKind != VacancyPayChangeKind.MOVE && changeKind != VacancyPayChangeKind.LOCK_BREAK) {
            throw new IllegalArgumentException("A later pay terms period comes from a MOVE or a LOCK_BREAK, not "
                    + changeKind);
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A " + changeKind + " period needs a reason");
        }
        String stripped = reason.strip();
        if (stripped.length() > REASON_MAX_LENGTH) {
            throw new IllegalArgumentException("A " + changeKind + " period needs a reason of at most "
                    + REASON_MAX_LENGTH + " characters (it has " + stripped.length() + ")");
        }
        if (vacancyPayChangeId == null) {
            throw new IllegalArgumentException("A " + changeKind + " period names the change that added it");
        }
        return new VacancyPayStructure(vacancyId, payStructureVersionId, effectiveFrom, changeKind, stripped,
                changedByAdminId, quoteSnapshot, vacancyPayChangeId);
    }
}
