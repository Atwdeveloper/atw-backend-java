package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeStatus;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNotice;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One payroll change notice as the admin list shows it (payroll redesign step 2d).
 *
 * @param sourceKind        what kind of change it is about
 * @param sourceId          the changed row (a statutory category version, a {@code payroll_setting} row or a
 *                          {@code minimum_wage_rate} row)
 * @param noticeKind        CHANGE, REMINDER or WITHDRAWN
 * @param title             what the change is, e.g. "Statutory change: ESIC"
 * @param effectiveFrom     the date the change starts (or was due to start)
 * @param lateNotice        whether the change was saved as a late government notice
 * @param status            PENDING while going out, DONE once every affected company was handled
 * @param companiesNotified how many companies were emailed
 * @param lastSummary       what the last run did; {@code null} before the first run ends
 * @param createdAt         when the notice was started
 * @param completedAt       when it went out; {@code null} while PENDING
 */
public record ChangeNoticeView(UUID id, ChangeSourceKind sourceKind, UUID sourceId, ChangeNoticeKind noticeKind,
                               String title, LocalDate effectiveFrom, boolean lateNotice, ChangeNoticeStatus status,
                               int companiesNotified, String lastSummary, Instant createdAt, Instant completedAt) {

    static ChangeNoticeView of(PayrollChangeNotice notice) {
        return new ChangeNoticeView(notice.getId(), notice.getSourceKind(), notice.getSourceId(), notice.getNoticeKind(),
                notice.getTitle(), notice.getEffectiveFrom(), notice.isLateNotice(), notice.getStatus(),
                notice.getCompaniesNotified(), notice.getLastSummary(), notice.getCreatedAt(), notice.getCompletedAt());
    }
}
