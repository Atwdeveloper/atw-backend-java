package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;

import java.util.List;

/**
 * The approvals queue's counts (payroll redesign step 1h-2): how many requests wait for a decision, and how many of
 * them are overdue (waiting 24 hours or more, plan §18 AJ-15), in total and per subject. Every subject is listed,
 * with zeros when nothing waits.
 */
public record AttendanceApprovalSummaryView(long pending, long overdue, List<SubjectCount> bySubject) {

    /** One subject's counts. */
    public record SubjectCount(ApprovalSubject subject, long pending, long overdue) {
    }
}
