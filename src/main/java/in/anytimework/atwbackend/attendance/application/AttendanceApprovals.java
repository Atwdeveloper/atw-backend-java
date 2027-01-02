package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The shared building blocks for attendance decisions (payroll redesign step 1h-2, plan §18 AL-2): opening a request
 * (which replaces the current one of the same subject), reading a day's current decisions, and the read rules that
 * {@link DayPayStatus} (the one finality rule of the day-final event, the payroll walk and the crediting routine) and
 * the trial clock build on. Deciding (approve, reject, bulk) and the queue are {@link AttendanceApprovalService}'s;
 * this class has no permission checks (the controllers' job).
 *
 * <p>Every write here must run while the day's {@code attendance} row is locked, the order every writer uses (lock the
 * day, then its decisions), so two requests on the same day never race.</p>
 *
 * <p><b>Credits on events</b> (payroll redesign step 1h-3, plan §18 AP-4). Every write that decides something about a
 * day - approve, reject, bulk approve, and a request opened self-approved by a manual entry or recorded units - is
 * followed, in the same transaction and while the row is still locked, by {@link AttendanceService#publishIfFinal}:
 * the day is credited once that transaction commits (when it has a credit to make then). A request opened pending
 * makes the day wait instead - all of it, or only its own extra pay for overtime and week-off work.</p>
 *
 * <p><b>Correction requests</b> (payroll redesign step 2a-2, plan §18 AS-57). A pending
 * {@link ApprovalSubject#CORRECTION} never makes a day wait: the day it corrects is already paid, and pays exactly the
 * same with or without it, so the read rules below leave it out. A new correction of a day replaces the day's current
 * one through {@link #open} (one current request per day, AS-49).</p>
 */
@Component
public class AttendanceApprovals {

    /** The permission that decides attendance; must match the controllers' {@code @PreAuthorize} and V54's row. */
    static final String APPROVE_PERMISSION = "attendance.approve";

    /** A pending decision this old or older is overdue (plan §18 AJ-15: a reminder after 24 hours; AL-6). */
    static final Duration OVERDUE_AFTER = Duration.ofHours(24);

    private static final Comparator<AttendanceApproval> OLDEST_FIRST = Comparator
            .comparing(AttendanceApproval::getRequestedAt)
            .thenComparing(AttendanceApproval::getSubject);

    private final AttendanceApprovalRepository approvals;
    private final AdminActorLookupService adminActorLookup;

    public AttendanceApprovals(AttendanceApprovalRepository approvals, AdminActorLookupService adminActorLookup) {
        this.approvals = approvals;
        this.adminActorLookup = adminActorLookup;
    }

    /** One day's current decisions (one per subject at most). */
    public List<AttendanceApproval> current(UUID attendanceId) {
        return approvals.findByAttendanceIdAndSupersededAtIsNull(attendanceId);
    }

    /** Every decision ever made on a day, superseded ones included, in the order they were made. */
    public List<AttendanceApproval> history(UUID attendanceId) {
        return approvals.findByAttendanceIdOrderByCreatedAtAsc(attendanceId);
    }

    /** The current decisions of several days in one query, by day; a day with none is missing from the map. */
    public Map<UUID, List<AttendanceApproval>> currentByDay(Collection<UUID> attendanceIds) {
        if (attendanceIds.isEmpty()) {
            return Map.of();
        }
        return approvals.findByAttendanceIdInAndSupersededAtIsNull(attendanceIds).stream()
                .collect(Collectors.groupingBy(AttendanceApproval::getAttendanceId));
    }

    /**
     * Saves a new request, first superseding the day's current decision of the same subject (a pending one is
     * cancelled, a decided one kept as history). When {@code selfApprove}, the maker approves it at once: no other
     * admin could (MS §7.4; the caller checked {@link #otherApproverExists}).
     */
    public AttendanceApproval open(AttendanceApproval request, boolean selfApprove) {
        approvals.findByAttendanceIdAndSubjectAndSupersededAtIsNull(request.getAttendanceId(), request.getSubject())
                .ifPresent(old -> {
                    old.supersede(request.getRequestedAt());
                    // Written before the insert: uq_attendance_approval_current allows one current row per subject,
                    // and Hibernate would otherwise flush the insert first.
                    approvals.saveAndFlush(old);
                });
        if (selfApprove) {
            request.selfApprove(request.getRequestedAt());
        }
        return approvals.save(request);
    }

    /** {@link #open(AttendanceApproval, boolean)} without self-approval: a worker's punch, the system or a flag asked. */
    public AttendanceApproval open(AttendanceApproval request) {
        return open(request, false);
    }

    /**
     * Supersedes the day's current decisions of these subjects (cancelling the pending ones): the request no longer
     * applies, for example the day was entered again or rejected.
     */
    public void supersede(UUID attendanceId, Collection<ApprovalSubject> subjects, Instant at) {
        boolean changed = false;
        for (AttendanceApproval approval : current(attendanceId)) {
            if (subjects.contains(approval.getSubject())) {
                approval.supersede(at);
                changed = true;
            }
        }
        if (changed) {
            approvals.flush();
        }
    }

    /**
     * Whether an admin other than the maker could approve: another ACTIVE super-admin, or another ACTIVE admin holding
     * {@value #APPROVE_PERMISSION}. When none can, a maker's request is self-approved at entry (MS §7.4).
     */
    public boolean otherApproverExists(UUID makerAdminId) {
        return adminActorLookup.existsOtherAdminWithPermission(makerAdminId, APPROVE_PERMISSION);
    }

    // ------------------------------------------------------------------------------------------- reading rules

    /** The current decision of {@code subject} among a day's current decisions, if any. */
    public static Optional<AttendanceApproval> currentOf(List<AttendanceApproval> current, ApprovalSubject subject) {
        return current.stream().filter(a -> a.getSubject() == subject && a.isCurrent()).findFirst();
    }

    /**
     * Whether any of the day's current decisions is still pending, a correction request left out: it holds no pay, so
     * a week-off or an absence it waits on is settled all the same (AS-57), and the walk, the settled mark and a Salary
     * paid day off never wait for it.
     */
    static boolean anyPending(List<AttendanceApproval> current) {
        return current.stream().anyMatch(a -> a.isCurrent() && a.isPending() && !a.isCorrection());
    }

    /**
     * Whether a decision about the day itself is pending, so the day isn't final yet (plan §18 AL-8, AJ-10). A
     * correction request never is ({@link ApprovalSubject#holdsDay()} is false for it, AS-57).
     */
    static boolean dayHeld(List<AttendanceApproval> current) {
        return current.stream().anyMatch(a -> a.isCurrent() && a.isPending() && a.getSubject().holdsDay());
    }

    /**
     * The day's current decisions still waiting, correction requests left out: a correction is refused while any of
     * these waits, at submit and again at approval (plan §18 AS-49), because a correction posted while, say, an overtime
     * decision waits could pay the same minutes twice. Oldest request first.
     */
    public static List<AttendanceApproval> pendingOtherThanCorrection(List<AttendanceApproval> current) {
        return current.stream()
                .filter(a -> a.isCurrent() && a.isPending() && !a.isCorrection())
                .sorted(OLDEST_FIRST)
                .toList();
    }

    /** {@link #pendingOtherThanCorrection(List)} of one day, read now: call it while the day's row is locked. */
    List<AttendanceApproval> pendingOtherThanCorrection(UUID attendanceId) {
        return pendingOtherThanCorrection(current(attendanceId));
    }

    /** Whether a Piece Rate day's units are recorded and decided: approved (perhaps fewer) or rejected (0 paid). */
    public static boolean unitsDecided(List<AttendanceApproval> current) {
        return currentOf(current, ApprovalSubject.UNITS).filter(a -> !a.isPending()).isPresent();
    }

    /** The units a decided Piece Rate day pays: the approved count, or 0 when rejected (plan §18 AN-4). */
    public static BigDecimal paidUnits(List<AttendanceApproval> current) {
        AttendanceApproval units = currentOf(current, ApprovalSubject.UNITS)
                .filter(a -> !a.isPending())
                .orElseThrow(() -> new IllegalStateException("The day's units aren't decided"));
        return units.getStatus().approved() ? units.getApprovedUnits() : BigDecimal.ZERO;
    }

    // --------------------------------------------------------------------------------------------------- views

    /** Display views of these decisions, oldest request first, actor names looked up in one query. */
    List<AttendanceApprovalView> views(Collection<AttendanceApproval> decisions, Instant now) {
        if (decisions.isEmpty()) {
            return List.of();
        }
        return views(decisions, adminActorLookup.findNames(adminIds(decisions)), now);
    }

    /** Display views of these decisions, oldest request first, with names from {@code names} (see {@link #adminIds}). */
    static List<AttendanceApprovalView> views(Collection<AttendanceApproval> decisions, Map<UUID, String> names,
                                              Instant now) {
        return decisions.stream().sorted(OLDEST_FIRST).map(d -> view(d, names, now)).toList();
    }

    /** Every admin id the decisions mention (makers and deciders), for one name lookup per page. */
    static Set<UUID> adminIds(Collection<AttendanceApproval> decisions) {
        Set<UUID> ids = new HashSet<>();
        for (AttendanceApproval d : decisions) {
            if (d.getRequestedByAdminId() != null) {
                ids.add(d.getRequestedByAdminId());
            }
            if (d.getDecidedByAdminId() != null) {
                ids.add(d.getDecidedByAdminId());
            }
        }
        return ids;
    }

    /** One decision's view with names from {@code names} (see {@link #adminIds}). */
    static AttendanceApprovalView view(AttendanceApproval d, Map<UUID, String> names, Instant now) {
        ActorRef requestedBy = d.getRequestedByAdminId() == null ? null
                : ActorRefs.fromAdminId(d.getRequestedByAdminId(), names);
        ActorRef decidedBy;
        if (d.getStatus() == ApprovalStatus.SYSTEM_APPROVED) {
            decidedBy = ActorRef.SYSTEM;
        } else if (d.getDecidedByAdminId() != null) {
            decidedBy = ActorRefs.fromAdminId(d.getDecidedByAdminId(), names);
        } else {
            decidedBy = null;
        }
        return new AttendanceApprovalView(d.getId(), d.getAttendanceId(), d.getSubject(), d.getStatus(), requestedBy,
                d.getRequestedAt(), d.getRequestedMinutes(), d.getApprovedMinutes(), d.getRequestedUnits(),
                d.getApprovedUnits(), d.getEnteredCheckInAt(), d.getEnteredCheckOutAt(), decidedBy, d.getDecidedAt(),
                d.getRejectReason(), d.getSupersededAt(), isOverdue(d, now));
    }

    /** Pending for {@link #OVERDUE_AFTER} or more. */
    static boolean isOverdue(AttendanceApproval d, Instant now) {
        return d.isPending() && !d.getRequestedAt().plus(OVERDUE_AFTER).isAfter(now);
    }
}
