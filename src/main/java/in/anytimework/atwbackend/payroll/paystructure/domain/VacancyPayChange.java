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

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * One saved change of running vacancies' pay terms by a Super Admin (table {@code vacancy_pay_change}, V89; payroll
 * redesign step 2e, plan §18 AW): a move to a newer version of the vacancy's Pay Structure
 * ({@link VacancyPayChangeKind#MOVE}, for one vacancy or every running vacancy of a type) or a lock break
 * ({@link VacancyPayChangeKind#LOCK_BREAK}: some company values of one vacancy changed on the same version). Each
 * vacancy it changed got a {@link VacancyPayStructure} period from {@link #getEffectiveFrom()} that names this row; the
 * workers to tell are its {@link VacancyPayChangeWorker} rows; its change notices (V88) point at it with the source
 * kind {@code VACANCY_PAY_CHANGE}.
 *
 * <p><b>Why one row per change.</b> A type move changes many vacancies at once. This row ties them together: one
 * record of who changed what, when and why (with the counts, and every changed and skipped vacancy in
 * {@link #getDetails()}), one notice to the companies, and one thing a Super Admin can cancel.</p>
 *
 * <p>What the change was is written once, by {@link #saved}: every column is {@code updatable = false} except the four
 * a cancel sets. {@link #cancel} is the only change afterwards: before the change's date a Super Admin can cancel it,
 * its periods are deleted (never used for pay) and this row stays, {@link VacancyPayChangeStatus#CANCELLED}, saying who
 * cancelled it, when and why.</p>
 *
 * <p>The factory and {@link #cancel} refuse every row the table's CHECKs refuse, so a programming mistake fails here
 * with a plain message instead of as a constraint error at flush. The service checks every rule a user can break first
 * and answers with a 422.</p>
 *
 * <p>{@link #getDetails()} is the JSON of the changed and skipped vacancies, written by the service with Jackson and
 * stored as JSONB, like {@link VacancyPayStructure#getQuoteSnapshot()}.</p>
 */
@Getter
@Entity
@Table(name = "vacancy_pay_change")
public class VacancyPayChange extends BaseEntity {

    /** The longest reason the table keeps (VARCHAR(500)), for the change and for its cancel. */
    public static final int REASON_MAX_LENGTH = 500;

    @Enumerated(EnumType.STRING)
    @Column(name = "change_kind", nullable = false, updatable = false, length = 20)
    private VacancyPayChangeKind changeKind;

    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, updatable = false, length = 20)
    private VacancyPayChangeScope scope;

    /** The vacancy's type (scope VACANCY), or the type whose running vacancies were moved (scope TYPE). */
    @Enumerated(EnumType.STRING)
    @Column(name = "vacancy_type", nullable = false, updatable = false, length = 20)
    private PayStructureType vacancyType;

    /** The vacancy changed, for {@link VacancyPayChangeScope#VACANCY}; {@code null} for a type move. */
    @Column(name = "vacancy_id", updatable = false)
    private UUID vacancyId;

    /** The Pay Structure version moved to (a move only); {@code null} for a lock break, which keeps the version. */
    @Column(name = "pay_structure_version_id", updatable = false)
    private UUID payStructureVersionId;

    /** The date the new pay terms start: the start of every period the change added. */
    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    /** Why the change was made (spaces trimmed). Internal: not emailed to companies. */
    @Column(name = "reason", nullable = false, updatable = false, length = REASON_MAX_LENGTH)
    private String reason;

    /** The Super Admin who saved the change; {@code null} once that admin is deleted. */
    @Column(name = "changed_by_admin_id", updatable = false)
    private UUID changedByAdminId;

    /** How many vacancies got a new period: at least 1 (a change that would change no vacancy is never saved). */
    @Column(name = "vacancies_changed", nullable = false, updatable = false)
    private int vacanciesChanged;

    /** How many running vacancies a type move left out, each listed with its reason in {@link #details}. */
    @Column(name = "vacancies_skipped", nullable = false, updatable = false)
    private int vacanciesSkipped;

    /** How many different workers the changed vacancies had when the change was saved. */
    @Column(name = "workers_to_notify", nullable = false, updatable = false)
    private int workersToNotify;

    /** Every changed and skipped vacancy, as JSON text (Postgres stores JSONB). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String details;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private VacancyPayChangeStatus status;

    /** When the change was cancelled; {@code null} while SAVED. */
    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    /** The Super Admin who cancelled the change; {@code null} while SAVED or once that admin is deleted. */
    @Column(name = "cancelled_by_admin_id")
    private UUID cancelledByAdminId;

    /** Why the change was cancelled (spaces trimmed); {@code null} while SAVED. Internal: not emailed. */
    @Column(name = "cancel_reason", length = REASON_MAX_LENGTH)
    private String cancelReason;

    protected VacancyPayChange() {
        // required by JPA
    }

    private VacancyPayChange(VacancyPayChangeKind changeKind, VacancyPayChangeScope scope,
                             PayStructureType vacancyType, UUID vacancyId, UUID payStructureVersionId,
                             LocalDate effectiveFrom, String reason, UUID changedByAdminId, int vacanciesChanged,
                             int vacanciesSkipped, int workersToNotify, String details) {
        this.changeKind = changeKind;
        this.scope = scope;
        this.vacancyType = vacancyType;
        this.vacancyId = vacancyId;
        this.payStructureVersionId = payStructureVersionId;
        this.effectiveFrom = effectiveFrom;
        this.reason = reason;
        this.changedByAdminId = changedByAdminId;
        this.vacanciesChanged = vacanciesChanged;
        this.vacanciesSkipped = vacanciesSkipped;
        this.workersToNotify = workersToNotify;
        this.details = details;
        this.status = VacancyPayChangeStatus.SAVED;
    }

    /**
     * A change as it is saved: {@link VacancyPayChangeStatus#SAVED}.
     *
     * @param changeKind            MOVE or LOCK_BREAK (publishing is not a change)
     * @param scope                 VACANCY (one vacancy) or TYPE (every running vacancy of a type; moves only)
     * @param vacancyType           the vacancy's type, or the type moved
     * @param vacancyId             the vacancy, exactly when the scope is VACANCY
     * @param payStructureVersionId the version moved to, exactly when the change is a MOVE
     * @param effectiveFrom         the date the new pay terms start
     * @param reason                why; stored without surrounding spaces
     * @param changedByAdminId      the Super Admin saving it (may be {@code null}, like the column)
     * @param vacanciesChanged      how many vacancies get a new period: at least 1
     * @param vacanciesSkipped      how many running vacancies were left out: 0 or more
     * @param workersToNotify       how many different workers the changed vacancies have: 0 or more
     * @param details               every changed and skipped vacancy, as JSON text
     * @throws NullPointerException     when the kind, scope, type or date is missing (its name is the message)
     * @throws IllegalArgumentException when the row would break one of the table's CHECKs: the kind is PUBLISH, the
     *                                  vacancy is missing for scope VACANCY or sent for scope TYPE, the version is
     *                                  missing for a MOVE or sent for a LOCK_BREAK, a LOCK_BREAK is for a whole type,
     *                                  the reason is missing, blank or longer than {@value #REASON_MAX_LENGTH}
     *                                  characters, no vacancy is changed, a count is negative, or the details are
     *                                  missing
     */
    public static VacancyPayChange saved(VacancyPayChangeKind changeKind, VacancyPayChangeScope scope,
                                         PayStructureType vacancyType, UUID vacancyId, UUID payStructureVersionId,
                                         LocalDate effectiveFrom, String reason, UUID changedByAdminId,
                                         int vacanciesChanged, int vacanciesSkipped, int workersToNotify,
                                         String details) {
        Objects.requireNonNull(changeKind, "changeKind");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(vacancyType, "vacancyType");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        if (changeKind == VacancyPayChangeKind.PUBLISH) {
            throw new IllegalArgumentException("Publishing is not a pay terms change: a change is a MOVE or a "
                    + "LOCK_BREAK");
        }
        if ((scope == VacancyPayChangeScope.VACANCY) != (vacancyId != null)) {
            throw new IllegalArgumentException("A change for one vacancy names it, and a change for a whole type names "
                    + "none (scope " + scope + ", vacancy " + vacancyId + ")");
        }
        if ((changeKind == VacancyPayChangeKind.MOVE) != (payStructureVersionId != null)) {
            throw new IllegalArgumentException("A move names the version it moves to, and a lock break names none ("
                    + changeKind + ", version " + payStructureVersionId + ")");
        }
        if (changeKind == VacancyPayChangeKind.LOCK_BREAK && scope != VacancyPayChangeScope.VACANCY) {
            throw new IllegalArgumentException("A lock break is for one vacancy, not a whole type");
        }
        String stripped = requireReason(reason, "A pay terms change");
        if (vacanciesChanged < 1) {
            throw new IllegalArgumentException("A pay terms change changes at least one vacancy (vacanciesChanged "
                    + vacanciesChanged + ")");
        }
        if (vacanciesSkipped < 0 || workersToNotify < 0) {
            throw new IllegalArgumentException("A pay terms change's counts can't be negative (vacanciesSkipped "
                    + vacanciesSkipped + ", workersToNotify " + workersToNotify + ")");
        }
        if (details == null || details.isBlank()) {
            throw new IllegalArgumentException("A pay terms change keeps its details, as JSON");
        }
        return new VacancyPayChange(changeKind, scope, vacancyType, vacancyId, payStructureVersionId, effectiveFrom,
                stripped, changedByAdminId, vacanciesChanged, vacanciesSkipped, workersToNotify, details);
    }

    /**
     * Cancels the change before its date (owner decision AW-4). The caller deletes its periods in the same transaction
     * (they were never used for pay) and tells the companies it was withdrawn; this row stays as the record of who
     * cancelled it, when and why. Nothing changes when a check fails.
     *
     * @param adminId the Super Admin cancelling it (may be {@code null}, like the column)
     * @param reason  why; stored without surrounding spaces
     * @param at      when
     * @throws IllegalStateException    when the change is already cancelled
     * @throws IllegalArgumentException when the reason is missing, blank or longer than {@value #REASON_MAX_LENGTH}
     *                                  characters
     * @throws NullPointerException     when {@code at} is missing
     */
    public void cancel(UUID adminId, String reason, Instant at) {
        if (isCancelled()) {
            throw new IllegalStateException("The pay terms change " + getId() + " is already cancelled.");
        }
        String stripped = requireReason(reason, "Cancelling a pay terms change");
        Objects.requireNonNull(at, "at");
        this.status = VacancyPayChangeStatus.CANCELLED;
        this.cancelledAt = at;
        this.cancelledByAdminId = adminId;
        this.cancelReason = stripped;
    }

    /** Whether a Super Admin cancelled the change (final: its periods are gone). */
    public boolean isCancelled() {
        return status == VacancyPayChangeStatus.CANCELLED;
    }

    /** The reason without surrounding spaces; refused when missing, blank or longer than the column. */
    private static String requireReason(String reason, String what) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException(what + " needs a reason");
        }
        String stripped = reason.strip();
        if (stripped.length() > REASON_MAX_LENGTH) {
            throw new IllegalArgumentException(what + " needs a reason of at most " + REASON_MAX_LENGTH
                    + " characters (it has " + stripped.length() + ")");
        }
        return stripped;
    }
}
