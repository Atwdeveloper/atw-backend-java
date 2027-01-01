package in.anytimework.atwbackend.vacancy.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One worker's application-or-assignment against one {@link Vacancy}.
 *
 * <p><strong>{@code status} vs. {@code assignmentEndedAt}/{@code assignmentEndedReason} - two
 * independent facts, deliberately not folded into one.</strong> {@code status} records the DECISION
 * outcome this application ever reached (still {@link VacancyApplicationStatus#PENDING}, or decided
 * {@code ACCEPTED}/{@code REJECTED}/{@code WITHDRAWN}) and, once {@code ACCEPTED}, never changes again -
 * it is a historical fact, not a live state. Whether an {@code ACCEPTED} row still represents a
 * currently ACTIVE assignment is instead read from {@code assignmentEndedAt} (null = still active); see
 * {@code V52__vacancy_application_assignment.sql}'s own comment for why the original V45 partial unique
 * index had to be corrected once this distinction was introduced - a worker whose assignment ended can
 * be directly re-assigned to the same vacancy later (e.g. an auto-refilled slot), which a NEW
 * {@code ACCEPTED} row with the SAME (vacancy, worker) pair represents correctly only because the index
 * now also requires {@code assignment_ended_at IS NULL}.</p>
 *
 * <p>{@code source} ({@link ApplicationSource}) distinguishes a worker's own application from an admin's
 * direct assignment - see that enum's own Javadoc for why this is a real column, not derived from
 * {@code assignedByAdminId}'s nullability. {@code vacancyId}/{@code workerId} are plain UUIDs -
 * {@code worker} is a different module, and {@code vacancy} (same module) is deliberately kept as a
 * plain id here too, consistent with how {@link Vacancy} itself never holds a collection of its
 * applications (the FK direction is child-to-parent only, same reasoning as every other satellite table
 * in this codebase).</p>
 */
@Getter
@Entity
@Table(name = "vacancy_application")
public class VacancyApplication extends BaseEntity {

    @Column(name = "vacancy_id", nullable = false)
    private UUID vacancyId;

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private VacancyApplicationStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20)
    private ApplicationSource source;

    @Column(name = "assigned_by_admin_id")
    private UUID assignedByAdminId;

    @Column(name = "responded_at")
    private Instant respondedAt;

    /** Null while this {@code ACCEPTED} assignment is still active - see class Javadoc. */
    @Column(name = "assignment_ended_at")
    private Instant assignmentEndedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "assignment_ended_reason", length = 30)
    private AssignmentEndedReason assignmentEndedReason;

    @Column(name = "assignment_ended_by_admin_id")
    private UUID assignmentEndedByAdminId;

    /** 1-5, required for a worker-fault removal, optional when {@code companyCaused} - see {@link #recordCompanyRemoval}. */
    @Column(name = "exit_rating")
    private Integer exitRating;

    /** {@code COMPANY_REMOVAL}-specific - see {@link WorkerRemovalReason}'s own Javadoc. */
    @Enumerated(EnumType.STRING)
    @Column(name = "removal_reason", length = 20)
    private WorkerRemovalReason removalReason;

    @Column(name = "company_caused", nullable = false)
    private boolean companyCaused;

    /**
     * When payroll finished with this assignment (column {@code payroll_settled_at}, V75); null while the payroll
     * sweep still has work to do here. The sweep sets it, through
     * {@code VacancyAssignmentEndingService#markPayrollSettled}, once a FINISHED assignment (ended, or its vacancy's
     * end date has passed) has every employed day credited and no held unpaid-trial credit left; from then on the
     * sweep stops visiting it. It is never cleared: once the end date has passed the vacancy can't be extended (plan
     * §18 BC-1), and the nightly expiry ends a booking only after it is set (BC-5). A payroll bookkeeping marker only:
     * it never changes {@code status} or whether the assignment is active (see this class's Javadoc).
     */
    @Column(name = "payroll_settled_at")
    private Instant payrollSettledAt;

    protected VacancyApplication() {
        // required by JPA
    }

    /**
     * A fresh, undecided WORKER-INITIATED application - {@code status} starts
     * {@link VacancyApplicationStatus#PENDING} (matching the DB default), {@code source} is
     * {@link ApplicationSource#WORKER_APPLIED}. No admin/direct-assign path uses this constructor - see
     * {@link #VacancyApplication(UUID, UUID, UUID, Instant)}. No service in this codebase calls this one
     * yet (a worker-facing self-apply flow does not exist this round); it is kept because nothing about
     * it is specific to the now-implemented direct-assign workflow.
     */
    public VacancyApplication(UUID vacancyId, UUID workerId) {
        this.vacancyId = vacancyId;
        this.workerId = workerId;
        this.status = VacancyApplicationStatus.PENDING;
        this.source = ApplicationSource.WORKER_APPLIED;
    }

    /**
     * An admin's DIRECT ASSIGNMENT - arrives already-decided: {@code status} starts
     * {@link VacancyApplicationStatus#ACCEPTED} (an admin assigning a worker is an immediate placement,
     * never a pending request awaiting the worker's own response), {@code source} is
     * {@link ApplicationSource#ADMIN_ASSIGNED}, and {@code respondedAt} is stamped to the same instant
     * (the "response" - an admin's decision - and the creation of this row are the same event). Takes
     * an externally-resolved {@code respondedAt} rather than calling {@code Instant.now()} itself, the
     * same testable-clock convention as {@code Vacancy#publish}.
     */
    public VacancyApplication(UUID vacancyId, UUID workerId, UUID assignedByAdminId, Instant respondedAt) {
        this.vacancyId = vacancyId;
        this.workerId = workerId;
        this.status = VacancyApplicationStatus.ACCEPTED;
        this.source = ApplicationSource.ADMIN_ASSIGNED;
        this.assignedByAdminId = assignedByAdminId;
        this.respondedAt = respondedAt;
    }

    /**
     * Records a COMPANY-INITIATED removal - the only {@link AssignmentEndedReason} with a real caller
     * this round (see that enum's own Javadoc for the other four, seeded but not yet wired). Deliberately
     * does NOT itself enforce "{@code exitRating}/{@code removalReason} required unless
     * {@code companyCaused}" - that is {@code VacancyApplicationService.removeWorker}'s job, the same
     * "dumb setter, service owns the EXTERNAL rule" convention {@link Vacancy}'s own class Javadoc
     * documents for that entity. Never clears or changes {@code status} - see this class's own Javadoc
     * for why {@code status} and "is the assignment still active" are deliberately independent facts.
     * Publishes nothing itself: the caller ({@code VacancyApplicationService.removeWorker}) publishes
     * {@code VacancyAssignmentEndedEvent} with the same {@code endedAt} (plan §18 AO-Q3).
     */
    public void recordCompanyRemoval(Instant endedAt, WorkerRemovalReason removalReason, Integer exitRating,
                                     boolean companyCaused, UUID endedByAdminId) {
        this.assignmentEndedAt = endedAt;
        this.assignmentEndedReason = AssignmentEndedReason.COMPANY_REMOVAL;
        this.assignmentEndedByAdminId = endedByAdminId;
        this.removalReason = removalReason;
        this.exitRating = exitRating;
        this.companyCaused = companyCaused;
    }

    /**
     * Records a SYSTEM/attendance-driven ending - {@link AssignmentEndedReason#AUTO_EXIT_ABSENCE} (the
     * 3-consecutive-unannounced-absence rule) or {@link AssignmentEndedReason#DAY1_NO_SHOW} (a worker's
     * very first scheduled day with no show at all). The counterpart to {@link #recordCompanyRemoval} for
     * the two {@link AssignmentEndedReason} values that entry never writes - deliberately leaves
     * {@code removalReason}/{@code exitRating}/{@code companyCaused}/{@code assignmentEndedByAdminId}
     * untouched (all stay null/false): per the governing spec neither an auto-exit nor a day-1 no-show
     * carries a rating impact or a human "who removed them" actor - there is no admin decision here, a
     * system rule simply fired. This still satisfies every V52 CHECK constraint on this table: {@code
     * chk_vacancy_application_removal_fields_require_company_removal}/{@code
     * chk_vacancy_application_removal_requires_reason_and_rating} both only constrain rows where {@code
     * assignmentEndedReason = COMPANY_REMOVAL}, which this method never writes. Never clears or changes
     * {@code status} - same reasoning as {@link #recordCompanyRemoval}. Publishes nothing itself: the caller
     * ({@code VacancyAssignmentLookupServiceImpl.endAssignment}, the only one) publishes
     * {@code VacancyAssignmentEndedEvent} with the same {@code endedAt} (plan §18 AO-Q3).
     */
    public void recordAttendanceDrivenEnd(Instant endedAt, AssignmentEndedReason reason) {
        this.assignmentEndedAt = endedAt;
        this.assignmentEndedReason = reason;
    }

    /**
     * Records an ending caused by the vacancy itself: {@link AssignmentEndedReason#VACANCY_ENDED} (it expired, plan §18
     * BC-5) or {@link AssignmentEndedReason#VACANCY_CANCELLED} (it was cancelled, step 2h). Like
     * {@link #recordAttendanceDrivenEnd} it carries no removal reason, rating or admin, never changes {@code status} and
     * publishes nothing: the caller publishes {@code VacancyAssignmentEndedEvent} with the same {@code endedAt}.
     *
     * @throws IllegalArgumentException for any other reason
     */
    public void recordVacancyEnd(Instant endedAt, AssignmentEndedReason reason) {
        if (reason != AssignmentEndedReason.VACANCY_ENDED && reason != AssignmentEndedReason.VACANCY_CANCELLED) {
            throw new IllegalArgumentException("Not an ending caused by the vacancy: " + reason);
        }
        this.assignmentEndedAt = Objects.requireNonNull(endedAt, "endedAt");
        this.assignmentEndedReason = reason;
    }

    /**
     * Records that payroll has finished with this assignment (see the {@code payrollSettledAt} field's Javadoc).
     * A "dumb setter" like the rest of this entity: whether the assignment is really finished is checked by the
     * caller ({@code VacancyAssignmentLookupServiceImpl#markPayrollSettled}), which knows the vacancy's end date.
     */
    public void markPayrollSettled(Instant at) {
        this.payrollSettledAt = Objects.requireNonNull(at, "at");
    }
}
