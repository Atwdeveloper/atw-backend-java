package in.anytimework.atwbackend.attendance.leave.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One worker's leave application against one {@code vacancy_application} (assignment) for one shift date -
 * applied BEFORE the shift it concerns (enforced at the application layer, see
 * {@code LeaveApplicationService#apply}'s own Javadoc for why this cannot be a column-level CHECK).
 *
 * <p>{@code status} distinguishes an explicit company decision ({@code APPROVED}/{@code REJECTED}) from
 * the no-response-within-the-window case ({@code SILENTLY_APPROVED}) - see {@link LeaveApplicationStatus}'s
 * own Javadoc. {@code elApplied} is true only once this day has been confirmed EL-covered (paid) by {@code
 * LeaveApplicationService} - a SALARY-vacancy-only concept; see {@code WorkerElBalance}.</p>
 *
 * <p>{@code vacancyApplicationId} is a plain UUID into the {@code vacancy} module's own
 * {@code vacancy_application} table - never a JPA relationship, resolved via {@code
 * vacancy.application.lookup.VacancyAssignmentLookupService} wherever this module needs the owning
 * worker/company/vacancy-type (this codebase's standing cross-module-reference convention).</p>
 */
@Getter
@Entity
@Table(name = "leave_application")
public class LeaveApplication extends BaseEntity {

    @Column(name = "vacancy_application_id", nullable = false)
    private UUID vacancyApplicationId;

    @Column(name = "leave_date", nullable = false)
    private LocalDate leaveDate;

    @Column(name = "applied_at", nullable = false)
    private Instant appliedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private LeaveApplicationStatus status;

    @Column(name = "decided_by_admin_id")
    private UUID decidedByAdminId;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "el_applied", nullable = false)
    private boolean elApplied;

    /**
     * A festival held this leave day's Earned Leave back (payroll redesign step 2f, plan §18 AY-6): not drawn at approval
     * because the day was a festival, or given back when it became one. Only such a day draws EL again when it stops
     * being a festival. Never true together with {@link #elApplied} (V97's CHECK).
     */
    @Column(name = "el_withheld_for_festival", nullable = false)
    private boolean elWithheldForFestival;

    /**
     * The day was removed from the vacancy by a cancel or shorten (payroll redesign step 2h, plan §18 BB-7) and its
     * Earned Leave went back; it draws EL again if an end-date extension brings the day back (BB-9). Never true
     * together with {@link #elApplied} (V101's CHECK).
     */
    @Column(name = "el_returned_for_removed_day", nullable = false)
    private boolean elReturnedForRemovedDay;

    protected LeaveApplication() {
        // required by JPA
    }

    /** A fresh application - always starts {@code PENDING}, {@code elApplied = false} (only ever flipped once approved - see {@link #markElApplied}). Takes an externally-resolved {@code appliedAt} rather than calling {@code Instant.now()} itself, same testable-clock convention as {@code Vacancy#publish}/{@code VacancyApplication}'s own admin-assign constructor. */
    public LeaveApplication(UUID vacancyApplicationId, LocalDate leaveDate, Instant appliedAt) {
        this.vacancyApplicationId = vacancyApplicationId;
        this.leaveDate = leaveDate;
        this.appliedAt = appliedAt;
        this.status = LeaveApplicationStatus.PENDING;
        this.elApplied = false;
    }

    /** An explicit company approval - distinct from {@link #markSilentlyApproved}, see {@link LeaveApplicationStatus}'s own Javadoc for why the two must stay tellable apart. */
    public void approve(UUID decidedByAdminId, Instant decidedAt) {
        this.status = LeaveApplicationStatus.APPROVED;
        this.decidedByAdminId = decidedByAdminId;
        this.decidedAt = decidedAt;
    }

    /** An explicit company rejection - never EL-covered (see {@link #markElApplied}'s own precondition, enforced by the service, and the DB CHECK backstop). */
    public void reject(UUID decidedByAdminId, Instant decidedAt) {
        this.status = LeaveApplicationStatus.REJECTED;
        this.decidedByAdminId = decidedByAdminId;
        this.decidedAt = decidedAt;
    }

    /** The "no response within the window" transition - deliberately leaves {@code decidedByAdminId}/{@code decidedAt} both null forever (nobody ever decided it; that is the entire point of this status). */
    public void markSilentlyApproved() {
        this.status = LeaveApplicationStatus.SILENTLY_APPROVED;
    }

    /** This leave day was confirmed EL-covered (drew down the worker's balance, so it is PAID) - the service must only call this once {@link #status} is {@code APPROVED} or {@code SILENTLY_APPROVED} (the DB CHECK {@code chk_leave_application_el_applied_requires_approval} backstops this). */
    public void markElApplied() {
        this.elApplied = true;
        this.elWithheldForFestival = false;
        this.elReturnedForRemovedDay = false;
    }

    /**
     * The leave day no longer draws Earned Leave (payroll redesign step 2f, plan §18 AY-6): it became a festival, which
     * pays the day, so the drawn day goes back to the balance and the day is marked held back by the festival. The
     * application stays approved.
     */
    public void returnElForFestival() {
        this.elApplied = false;
        this.elWithheldForFestival = true;
    }

    /**
     * The leave day no longer draws Earned Leave because it was removed from the vacancy (payroll redesign step 2h, plan
     * §18 BB-7): the company cancelled or shortened it, so the drawn day goes back to the balance and the day is marked,
     * so it draws EL again if an extension brings it back (BB-9). The application stays approved.
     */
    public void returnElForRemovedDay() {
        this.elApplied = false;
        this.elWithheldForFestival = false;
        this.elReturnedForRemovedDay = true;
    }

    /** The removed day came back with an extension: it draws EL again when the balance allows, else stays unpaid. */
    public void clearElReturnedForRemovedDay() {
        this.elReturnedForRemovedDay = false;
    }

    /** No Earned Leave drawn because the leave day is a festival (AY-6): it draws EL if the day stops being one. */
    public void withholdElForFestival() {
        this.elWithheldForFestival = true;
    }

    /** The festival hold is settled: the day drew EL again, or stays unpaid (excused) leave for want of balance. */
    public void clearElWithheldForFestival() {
        this.elWithheldForFestival = false;
    }
}
