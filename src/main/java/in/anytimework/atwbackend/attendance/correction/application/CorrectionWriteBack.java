package in.anytimework.atwbackend.attendance.correction.application;

import in.anytimework.atwbackend.attendance.application.AttendanceApprovals;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionFactsCheck.DayState;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionFactsCheck.Facts;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.cut;

/**
 * The one write-back of an attendance correction (plan §18 AS-44, §5.2): the corrected facts written to the day, and
 * the decisions they bring. An approval writes them to the day itself and saves its decisions ({@link #apply}); a
 * preview writes them to an unsaved copy of the day and keeps its decisions in memory ({@link #simulate}). So what a
 * preview shows is exactly what the approval posts.
 *
 * <p>Split out of {@link AttendanceCorrectionService} as a pure move (plan {@code docs/payroll-redesign-plan.md} §18
 * BC-10). Not a bean: the service builds it over the beans it already has, so its constructor doesn't change. It
 * keeps no state between calls.</p>
 */
final class CorrectionWriteBack {

    /**
     * The decisions a correction to absent ends: everything about the worked day. Its week-off decision is kept, as a
     * manual entry keeps it (AS-16): were it ended, a later correction back to worked would open a new one, and the
     * week-off work credit it once paid would never be corrected back.
     */
    private static final Set<ApprovalSubject> ENDED_BY_ABSENT =
            EnumSet.complementOf(EnumSet.of(ApprovalSubject.CORRECTION, ApprovalSubject.WEEK_OFF_WORK));

    private final AttendanceApprovals approvals;
    private final AttendanceDayCreditor creditor;

    CorrectionWriteBack(AttendanceApprovals approvals, AttendanceDayCreditor creditor) {
        this.approvals = approvals;
        this.creditor = creditor;
    }

    /** Where the write-back's decisions go: the day's own (the approval) or an in-memory list (a preview). */
    private interface Decisions {

        /** The day's current decisions, as the write-back has left them so far. */
        List<AttendanceApproval> current();

        /** Ends the day's current decisions of these subjects (a pending one is cancelled). */
        void supersede(Collection<ApprovalSubject> subjects);

        /** Adds a decision, ending the day's current one of its subject. */
        void open(AttendanceApproval decision);
    }

    /** The day's own decisions, written (the approval). */
    private final class StoredDecisions implements Decisions {

        private final UUID attendanceId;
        private final Instant now;

        StoredDecisions(UUID attendanceId, Instant now) {
            this.attendanceId = attendanceId;
            this.now = now;
        }

        @Override
        public List<AttendanceApproval> current() {
            return approvals.current(attendanceId);
        }

        @Override
        public void supersede(Collection<ApprovalSubject> subjects) {
            approvals.supersede(attendanceId, subjects, now);
        }

        @Override
        public void open(AttendanceApproval decision) {
            approvals.open(decision, false); // decided already: open only replaces the current one and saves it
        }
    }

    /**
     * The day's decisions in memory (a preview): never the managed entities changed, so a preview writes nothing, even
     * inside the submit's read-write transaction.
     */
    private static final class SimulatedDecisions implements Decisions {

        private final List<AttendanceApproval> decisions;

        SimulatedDecisions(List<AttendanceApproval> current) {
            this.decisions = new ArrayList<>(current);
        }

        @Override
        public List<AttendanceApproval> current() {
            return List.copyOf(decisions);
        }

        @Override
        public void supersede(Collection<ApprovalSubject> subjects) {
            decisions.removeIf(d -> subjects.contains(d.getSubject()));
        }

        @Override
        public void open(AttendanceApproval decision) {
            decisions.removeIf(d -> d.getSubject() == decision.getSubject());
            decisions.add(decision);
        }
    }

    /** The day after a preview's write-back: the unsaved copy, its decisions, and the request payroll is handed. */
    record Simulation(Attendance facts, List<AttendanceApproval> decisions, PayrollIngestionRequest request) {
    }

    /**
     * The preview's write-back (AS-44): the same {@link #writeBack} the approval runs, on an unsaved copy of the day and
     * an in-memory list of its decisions, and the request built from them exactly as the approval builds it.
     */
    Simulation simulate(DayState day, Facts facts, UUID maker, UUID decider, Instant now) {
        Attendance copy = day.row().unsavedCopy();
        SimulatedDecisions decisions = new SimulatedDecisions(day.current());
        writeBack(copy, day.attendanceId(), facts, decisions, maker, decider, false, now);
        List<AttendanceApproval> after = decisions.current();
        return new Simulation(copy, after, creditor.correctedRequest(day.ctx(), day.attendanceId(), copy, after));
    }

    /**
     * The approval's write-back (AS-56): {@link #writeBack} on the day's row itself, its decisions written
     * ({@link StoredDecisions}).
     */
    void apply(Attendance row, Facts facts, UUID maker, UUID decider, boolean selfApproved, Instant now) {
        writeBack(row, row.getId(), facts, new StoredDecisions(row.getId(), now), maker, decider, selfApproved, now);
    }

    /**
     * Writes the corrected facts to {@code target} and the decisions they bring to {@code decisions} (§5.2), the one
     * write-back of a preview and an approval:
     * <ul>
     *   <li>absent: the day becomes {@code facts.status()} without times, overtime or units
     *       ({@link Attendance#correctToAbsent}), and its decisions about the worked day end (AS-52);</li>
     *   <li>worked: the times, status and recorded overtime ({@link Attendance#applyCorrection}, a changed time marked
     *       as entered by hand by the maker, AS-60); changed Piece Rate units get a decided UNITS row; in Manual
     *       overtime mode a decided OVERTIME row carries the approved minutes, while in Auto mode (or when the times
     *       record none) the day's overtime decision ends, so the recorded minutes are paid as for any check-out
     *       (AS-50); a newly worked week-off in Manual week-off mode gets a WEEK_OFF_WORK request, self-approved by
     *       the rule a manual entry uses (AS-51).</li>
     * </ul>
     * The decided rows are made by the maker and decided by {@code decider}: APPROVED, or SELF_APPROVED (decided by the
     * maker) when the correction is self-approved.
     */
    private void writeBack(Attendance target, UUID attendanceId, Facts facts, Decisions decisions, UUID maker,
                           UUID decider, boolean selfApproved, Instant now) {
        if (facts.absent()) {
            target.correctToAbsent(facts.status());
            decisions.supersede(ENDED_BY_ABSENT);
            return;
        }
        target.applyCorrection(facts.checkInAt(), facts.checkOutAt(), facts.recordedOvertime(),
                facts.unitsChange() ? facts.units() : null, maker != null ? maker : decider, AttendanceStatus.PRESENT);
        if (facts.unitsChange()) {
            AttendanceApproval units = AttendanceApproval.units(attendanceId, facts.units(), maker, now);
            if (selfApproved) {
                units.selfApprove(now);
            } else {
                units.approve(decider, now, null, facts.units());
            }
            decisions.open(units);
        }
        if (facts.overtimeManual() && facts.recordedOvertime() != null && facts.recordedOvertime() > 0) {
            decideOvertime(attendanceId, facts, decisions, maker, decider, selfApproved, now);
        } else {
            decisions.supersede(EnumSet.of(ApprovalSubject.OVERTIME));
        }
        if (facts.opensWeekOffWork()) {
            AttendanceApproval weekOffWork = AttendanceApproval.request(attendanceId, ApprovalSubject.WEEK_OFF_WORK,
                    maker, now);
            if (maker != null && !approvals.otherApproverExists(maker)) {
                weekOffWork.selfApprove(now);
            }
            decisions.open(weekOffWork);
        }
    }

    /**
     * Manual overtime mode, the corrected times recording overtime (more than 0 minutes; with none, the day's OVERTIME
     * decision is simply ended) (AS-50): a decided OVERTIME row for those recorded
     * minutes - approved for the correction's minutes when above 0, rejected ("Corrected to no overtime: ...") when 0.
     * The day's current decision is kept when it already says exactly that.
     */
    private void decideOvertime(UUID attendanceId, Facts facts, Decisions decisions, UUID maker, UUID decider,
                                boolean selfApproved, Instant now) {
        int recorded = facts.recordedOvertime();
        int approved = facts.approvedOvertime();
        Optional<AttendanceApproval> existing =
                AttendanceApprovals.currentOf(decisions.current(), ApprovalSubject.OVERTIME);
        AttendanceApproval overtime;
        if (approved > 0) {
            if (existing.filter(d -> d.getStatus().approved() && Objects.equals(d.getRequestedMinutes(), recorded)
                    && Objects.equals(d.getApprovedMinutes(), approved)).isPresent()) {
                return;
            }
            overtime = AttendanceApproval.overtime(attendanceId, recorded, maker, now);
            if (selfApproved) {
                // A self-approved correction's rows are SELF_APPROVED (AS-55), with fewer minutes than recorded too.
                overtime.selfApprove(now, approved, null);
            } else {
                overtime.approve(decider, now, approved, null);
            }
        } else {
            if (existing.filter(d -> d.getStatus() == ApprovalStatus.REJECTED
                    && Objects.equals(d.getRequestedMinutes(), recorded)).isPresent()) {
                return;
            }
            overtime = AttendanceApproval.overtime(attendanceId, recorded, maker, now);
            overtime.reject(decider, now, cut("Corrected to no overtime: " + facts.reason()));
        }
        decisions.open(overtime);
    }
}
