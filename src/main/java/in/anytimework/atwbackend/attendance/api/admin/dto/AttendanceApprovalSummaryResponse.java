package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.AttendanceApprovalSummaryView;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "How many attendance requests wait for a decision, and how many of them are overdue (waiting "
        + "24 hours or more), in total and per subject. Every subject is listed, with zeros when nothing waits.")
public record AttendanceApprovalSummaryResponse(long pending, long overdue, List<SubjectCount> bySubject) {

    @Schema(description = "One subject's counts.")
    public record SubjectCount(ApprovalSubject subject, long pending, long overdue) {
    }

    public static AttendanceApprovalSummaryResponse from(AttendanceApprovalSummaryView v) {
        return new AttendanceApprovalSummaryResponse(v.pending(), v.overdue(), v.bySubject().stream()
                .map(c -> new SubjectCount(c.subject(), c.pending(), c.overdue())).toList());
    }
}
