package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository.LateNoticePostedTotals;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollLateNoticeArrears;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollLateNoticeArrearsRepository;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader.LateNoticeWithNeighbours;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The late-notices list (step 2a-3, plan §18 AT-10): every late government notice, newest saved first, with what payroll
 * did about the credits already made for its dates. Read-only; the permission ({@code payroll.view_credits}) is checked
 * by {@code AdminPayrollLateNoticeController}.
 *
 * <p>Flow: the controller → {@link #list} → the statutory reader (the notices, the versions they replaced and where
 * their ranges end, in a few batch queries) → one query for payroll's progress rows → one grouped query for what was
 * posted. A fixed number of queries whatever the count; late notices are rare (a few a year).</p>
 */
@Service
@Transactional(readOnly = true)
public class LateNoticeArrearsQueryService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(6);

    private static final Comparator<LateNoticeArrearsView> NEWEST_SAVED_FIRST = Comparator
            .comparing(LateNoticeArrearsView::savedAt, Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
            .thenComparing(LateNoticeArrearsView::statutoryCategoryVersionId);

    private final StatutoryVersionReader statutoryVersions;
    private final PayrollLateNoticeArrearsRepository arrears;
    private final PayrollCorrectionRepository corrections;

    public LateNoticeArrearsQueryService(StatutoryVersionReader statutoryVersions,
                                         PayrollLateNoticeArrearsRepository arrears,
                                         PayrollCorrectionRepository corrections) {
        this.statutoryVersions = statutoryVersions;
        this.arrears = arrears;
        this.corrections = corrections;
    }

    /** Every late notice, newest saved first; an empty list when there is none. */
    public List<LateNoticeArrearsView> list() {
        List<LateNoticeWithNeighbours> notices = statutoryVersions.liveLateNoticesWithNeighbours();
        if (notices.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = notices.stream().map(n -> n.notice().version().id()).toList();
        Map<UUID, PayrollLateNoticeArrears> runs = arrears.findAllById(ids).stream()
                .collect(Collectors.toMap(PayrollLateNoticeArrears::getStatutoryCategoryVersionId, Function.identity()));
        Map<UUID, LateNoticePostedTotals> posted = corrections.sumPostedByLateNotice(ids).stream()
                .collect(Collectors.toMap(LateNoticePostedTotals::getStatutoryCategoryVersionId, Function.identity()));
        return notices.stream()
                .map(n -> view(n, runs.get(n.notice().version().id()), posted.get(n.notice().version().id())))
                .sorted(NEWEST_SAVED_FIRST)
                .toList();
    }

    private static LateNoticeArrearsView view(LateNoticeWithNeighbours n, PayrollLateNoticeArrears run,
                                              LateNoticePostedTotals totals) {
        StatutoryVersionView version = n.notice().version();
        List<LateNoticeArrearsView.RateChange> rateChanges = n.previous() == null ? List.of()
                : LateNoticeComparison.compare(n.previous(), version).rateChanges().stream()
                .map(c -> new LateNoticeArrearsView.RateChange(c.componentId(), c.name(), c.paidBy(),
                        c.oldRatePercent(), c.newRatePercent()))
                .toList();
        return new LateNoticeArrearsView(version.id(), n.notice().categoryId(), n.notice().categoryCode(),
                n.notice().categoryName(), version.effectiveFrom(),
                n.nextLiveDate() == null ? null : n.nextLiveDate().minusDays(1),
                version.reason(), version.createdAt(), version.createdBy(), status(run),
                run == null ? null : run.getNotAutomaticReason(),
                rateChanges,
                totals == null || totals.getDaysPosted() == null ? 0 : totals.getDaysPosted(),
                totals == null || totals.getCreditsPosted() == null ? 0 : totals.getCreditsPosted(),
                amount(totals == null ? null : totals.getWorkerStatutoryTotal()),
                amount(totals == null ? null : totals.getCompanyStatutoryTotal()),
                run == null ? null : run.getLastRunAt(),
                run == null ? null : run.getCompletedAt(),
                run == null ? null : run.getLastSummary());
    }

    private static LateNoticeArrearsView.Status status(PayrollLateNoticeArrears run) {
        if (run == null) {
            return LateNoticeArrearsView.Status.NOT_STARTED;
        }
        return switch (run.getStatus()) {
            case PENDING -> LateNoticeArrearsView.Status.PENDING;
            case DONE -> LateNoticeArrearsView.Status.DONE;
            case NOT_AUTOMATIC -> LateNoticeArrearsView.Status.NOT_AUTOMATIC;
        };
    }

    private static BigDecimal amount(BigDecimal value) {
        return value == null ? ZERO : value;
    }
}
