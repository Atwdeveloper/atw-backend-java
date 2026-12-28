package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollLateNoticeArrearsService;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsPoster.ArrearsDayRequest;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsPoster.ArrearsDayResult;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeCandidateDays.CandidateDay;
import in.anytimework.atwbackend.payroll.credit.domain.LateNoticeArrearsStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollLateNoticeArrears;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollLateNoticeArrearsRepository;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Works a late government notice's arrears through (payroll redesign step 2a-3; plan §18 AS-22, AT-1, AT-5, AT-10,
 * AT-13, AT-15): when a Super Admin saves a statutory change for a date that has already started, the credits already
 * made for the notice's dates get the rate difference as arrears corrections. A pass runs right after the save commits
 * ({@link LateNoticeArrearsListener}) and, for every notice still pending, as the nightly job's last step
 * ({@link #runPending}).
 *
 * <p><b>A pass</b> ({@link #runPass}): the notice's row ({@code payroll_late_notice_arrears}) is added the first time
 * payroll looks at it, as PENDING. The notice is compared with the live version it replaced: a new category's first
 * version changes no credit (DONE, AT-13); a notice that changes more than rates gets no automatic arrears at all
 * (NOT_AUTOMATIC, AS-22); one that changes only names or report fields changes no money (DONE, AT-8). Otherwise the
 * days in the notice's range that may owe arrears are read in pages ({@link LateNoticeCandidateDays}) and each is
 * posted by {@link LateNoticeArrearsPoster} in its own short transaction, so one failing day undoes only itself and
 * is counted, and the pass goes on. A pass with no failed day makes the notice DONE; one with a failed day leaves it
 * PENDING for the next night (AT-10).</p>
 *
 * <p><b>The settle time.</b> Only a pass that starts at least {@code atw.payroll.late-notice-arrears.settle-time}
 * (10 minutes) after the notice was saved may make it DONE. A day credited at the moment the notice was saved (a
 * check-out whose transaction read the old law just before the save committed, and committed just after the pass
 * looked for its days) would otherwise be missed for good, since a DONE notice never runs again. So the pass right
 * after the save posts the arrears but leaves a rate notice PENDING, and the nightly pass looks once more and finishes
 * it. The decisions that read no credit (a new category, only names, more than rates) finish at once.</p>
 *
 * <p><b>Transactions.</b> Neither method is transactional: the row's reads and writes run in short transactions of
 * their own ({@link TransactionTemplate}), the days in the poster's, so a long pass holds no connection or lock
 * between them. Two passes of one notice at the same moment (the save's and the night's) are safe: each day is posted
 * once under its assignment's lock, and the notice's final state is written under the row's lock, where the second
 * pass finds the first's and keeps it.</p>
 */
@Service
public class LateNoticeArrearsServiceImpl implements PayrollLateNoticeArrearsService {

    private static final Logger log = LoggerFactory.getLogger(LateNoticeArrearsServiceImpl.class);

    /** A new category's back-dated first version (plan §18 AT-13). */
    static final String NEW_CATEGORY = "New category: no credit already made changes.";
    /** A notice that changes only names or report fields (plan §18 AT-8). */
    static final String ONLY_NAMES = "Only names or report fields changed: no credit already made changes.";
    /** The start of a NOT_AUTOMATIC notice's reason (plan §18 AS-22). */
    static final String NOT_ONLY_RATES = "Not only a rate change: ";

    /** The longest reason and change summary an arrears header keeps ({@code payroll_correction}, VARCHAR(500)). */
    private static final int HEADER_TEXT_MAX_LENGTH = 500;

    /** Added to a pass's summary when it started within the settle time (the class Javadoc). */
    static final String RECHECK_TONIGHT = " The next nightly run checks once more for days credited while the notice"
            + " was being saved.";

    private final StatutoryVersionReader versionReader;
    private final PayrollLateNoticeArrearsRepository arrearsRows;
    private final LateNoticeArrearsPoster poster;
    private final LateNoticeCandidateDays candidateDays;
    private final EntityManager entityManager;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Duration settleTime;

    LateNoticeArrearsServiceImpl(StatutoryVersionReader versionReader, PayrollLateNoticeArrearsRepository arrearsRows,
                                 LateNoticeArrearsPoster poster, LateNoticeCandidateDays candidateDays,
                                 EntityManager entityManager, PlatformTransactionManager transactionManager,
                                 Clock clock,
                                 @Value("${atw.payroll.late-notice-arrears.settle-time:PT10M}") Duration settleTime) {
        this.versionReader = versionReader;
        this.arrearsRows = arrearsRows;
        this.poster = poster;
        this.candidateDays = candidateDays;
        this.entityManager = entityManager;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.settleTime = Objects.requireNonNull(settleTime, "settleTime");
        if (settleTime.isNegative()) {
            throw new IllegalArgumentException("atw.payroll.late-notice-arrears.settle-time can't be negative");
        }
    }

    /**
     * One pass of a late notice (the class Javadoc has the steps). Safe to call any number of times and at the same
     * moment as another pass of the notice: a finished notice is never run again, and a day is never posted twice.
     *
     * @param statutoryCategoryVersionId the notice (its statutory category version id)
     * @return what the pass did; a {@code null} status (nothing written) when the version isn't a live late notice
     */
    public LateNoticeRunResult runPass(UUID statutoryCategoryVersionId) {
        Objects.requireNonNull(statutoryCategoryVersionId, "statutoryCategoryVersionId");
        Instant passStart = clock.instant();
        Optional<StatutoryVersionReader.LateNotice> found = versionReader.version(statutoryCategoryVersionId);
        if (found.isEmpty() || !isLiveLateNotice(found.get().version())) {
            log.info("Statutory version {} isn't a live late notice, so it gets no arrears pass",
                    statutoryCategoryVersionId);
            return LateNoticeRunResult.NOT_A_LIVE_LATE_NOTICE;
        }
        StatutoryVersionReader.LateNotice notice = found.get();
        StatutoryVersionView version = notice.version();
        UUID versionId = version.id();

        // The notice's row: added the first time payroll looks at it (two passes at once add it once).
        LateNoticeArrearsStatus status = transactions.execute(tx -> {
            arrearsRows.insertIfAbsent(versionId);
            return arrearsRows.findById(versionId)
                    .orElseThrow(() -> new IllegalStateException("Late notice " + versionId + " has no arrears row"))
                    .getStatus();
        });
        if (status != LateNoticeArrearsStatus.PENDING) {
            return LateNoticeRunResult.finished(status);
        }

        // What the notice changes against the live version it replaced.
        Optional<StatutoryVersionView> previous = versionReader.previousLive(versionId);
        if (previous.isEmpty()) {
            return finish(versionId, row -> row.markDone(clock.instant(), NEW_CATEGORY), Counts.NONE);
        }
        LateNoticeComparison.Result comparison = LateNoticeComparison.compare(previous.get(), version);
        if (!comparison.rateOnly()) {
            String reason = NOT_ONLY_RATES + String.join("; ", comparison.reasons());
            log.info("Late notice {} changes more than rates, so it gets no automatic arrears: {}", versionId,
                    reason);
            return finish(versionId, row -> row.markNotAutomatic(clock.instant(), reason), Counts.NONE);
        }
        if (comparison.rateChanges().isEmpty()) {
            return finish(versionId, row -> row.markDone(clock.instant(), ONLY_NAMES), Counts.NONE);
        }

        // The days of the notice's range that may owe arrears, a page at a time; each day in its own transaction.
        LocalDate from = version.effectiveFrom();
        LocalDate to = versionReader.nextLiveDate(versionId).orElse(LateNoticeCandidateDays.OPEN_END);
        Set<UUID> componentIds = versionReader.componentIds(notice.categoryId());
        Map<UUID, StatutoryRowView> rowsByComponent = new LinkedHashMap<>();
        version.rows().forEach(row -> rowsByComponent.putIfAbsent(row.componentId(), row));
        Map<UUID, StatutoryRowView> targetRows = Map.copyOf(rowsByComponent);
        Set<UUID> noticeRateIds = version.rows().stream()
                .map(StatutoryRowView::rateId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, StatutoryVersionView> knownVersions = Map.of(versionId, version, previous.get().id(),
                previous.get());
        String reason = headerReason(notice);

        Counts counts = Counts.NONE;
        CandidateDay after = null;
        while (true) {
            List<CandidateDay> page = candidateDays.page(versionId, from, to, componentIds, noticeRateIds, after);
            for (CandidateDay day : page) {
                counts = counts.plus(postDay(new ArrearsDayRequest(versionId, notice, targetRows, reason,
                        day.assignmentId(), day.date(), knownVersions)));
            }
            if (page.size() < LateNoticeCandidateDays.PAGE_SIZE) {
                break;
            }
            after = page.getLast();
        }

        boolean settled = settled(version, passStart);
        String summary = counts.summary() + (settled ? "" : RECHECK_TONIGHT);
        log.info("Late notice {} arrears pass: {}", versionId, summary);
        Counts done = counts;
        return finish(versionId, row -> {
            if (done.daysFailed() == 0 && settled) {
                row.markDone(clock.instant(), summary);
            } else {
                row.markRun(clock.instant(), summary);
            }
        }, counts);
    }

    /**
     * Whether a pass that started at {@code passStart} may finish the notice: it started at least the settle time after
     * the notice was saved (the class Javadoc), so every day credited under the old law has committed by then.
     */
    private boolean settled(StatutoryVersionView version, Instant passStart) {
        Instant savedAt = version.createdAt();
        return savedAt == null || !passStart.isBefore(savedAt.plus(settleTime));
    }

    /**
     * Nightly: a pass for every live late notice payroll hasn't finished with (no row yet, or PENDING), oldest saved
     * first; one failing notice is logged and counted, and the others still run.
     */
    @Override
    public String runPending() {
        List<StatutoryVersionReader.LateNotice> notices = versionReader.liveLateNotices();
        if (notices.isEmpty()) {
            return "no late notice waiting";
        }
        List<UUID> ids = notices.stream().map(n -> n.version().id()).toList();
        Map<UUID, LateNoticeArrearsStatus> statusById = new HashMap<>();
        transactions.executeWithoutResult(tx -> arrearsRows.findAllById(ids)
                .forEach(row -> statusById.put(row.getId(), row.getStatus())));
        List<UUID> waiting = ids.stream()
                .filter(id -> statusById.getOrDefault(id, LateNoticeArrearsStatus.PENDING)
                        == LateNoticeArrearsStatus.PENDING)
                .toList();
        if (waiting.isEmpty()) {
            return "no late notice waiting";
        }
        int daysPosted = 0;
        int linesNotAutomatic = 0;
        int daysFailed = 0;
        int noticesFailed = 0;
        for (UUID id : waiting) {
            try {
                LateNoticeRunResult result = runPass(id);
                daysPosted += result.daysPosted();
                linesNotAutomatic += result.linesNotAutomatic();
                daysFailed += result.daysFailed();
            } catch (RuntimeException e) {
                log.error("The arrears pass of late notice {} failed; the next night runs it again", id, e);
                noticesFailed++;
            }
        }
        return waiting.size() + " notice(s): " + daysPosted + " day(s) posted, " + linesNotAutomatic
                + " line(s) not automatic, " + daysFailed + " day(s) failed"
                + (noticesFailed == 0 ? "" : ", " + noticesFailed + " notice(s) failed");
    }

    /** Posts one day; a day that fails is logged and counted, and the pass goes on (AT-15). */
    private Counts postDay(ArrearsDayRequest request) {
        try {
            ArrearsDayResult result = poster.postArrearsDay(request);
            return new Counts(result.correctionId() == null ? 0 : 1, result.creditsPosted(),
                    result.linesNotAutomatic(), 0);
        } catch (ApplicationException e) {
            log.warn("Late notice {} arrears for assignment {} on {} weren't posted: {}", request.versionId(),
                    request.assignmentId(), request.date(), e.getMessage());
            return Counts.FAILED_DAY;
        } catch (RuntimeException e) {
            log.warn("Late notice {} arrears for assignment {} on {} weren't posted: {}", request.versionId(),
                    request.assignmentId(), request.date(), e.getMessage(), e);
            return Counts.FAILED_DAY;
        }
    }

    /**
     * Writes the notice's state at the end of a pass, under the row's lock: when another pass of the notice finished
     * it meanwhile, its state is kept (a finished notice never changes again).
     */
    private LateNoticeRunResult finish(UUID versionId, Consumer<PayrollLateNoticeArrears> change, Counts counts) {
        LateNoticeArrearsStatus status = transactions.execute(tx -> {
            PayrollLateNoticeArrears row = entityManager.find(PayrollLateNoticeArrears.class, versionId,
                    LockModeType.PESSIMISTIC_WRITE);
            if (row == null) {
                throw new IllegalStateException("Late notice " + versionId + " has no arrears row");
            }
            if (!row.isFinished()) {
                change.accept(row);
            }
            return row.getStatus();
        });
        return new LateNoticeRunResult(status, counts.daysPosted(), counts.creditsPosted(), counts.linesNotAutomatic(),
                counts.daysFailed());
    }

    /** A version the arrears are for: live (not cancelled) and saved as a late notice. */
    private static boolean isLiveLateNotice(StatutoryVersionView version) {
        return version.status() == StatutoryVersionStatus.ACTIVE && version.lateNotice();
    }

    /**
     * The arrears header's reason (plan §18 AT-6), e.g. {@code Late government notice (ESIC from 01-Apr-2026): ESIC
     * notice of 18 May}, cut to the column.
     */
    static String headerReason(StatutoryVersionReader.LateNotice notice) {
        String text = "Late government notice (" + notice.categoryName() + " from "
                + PayText.date(notice.version().effectiveFrom()) + ")";
        String noticeReason = notice.version().reason();
        if (noticeReason != null && !noticeReason.isBlank()) {
            text += ": " + noticeReason.strip();
        }
        return cut(text);
    }

    /**
     * An arrears header's change summary (plan §18 AT-6): every rate the notice changes against one version, e.g.
     * {@code Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026}, cut to the column.
     */
    static String changeSummary(LateNoticeComparison.Result comparison, LocalDate from) {
        return changeSummary(List.of(comparison), from);
    }

    /**
     * An arrears header's change summary (plan §18 AT-6) for the comparisons a day's arrears were worked out from (the
     * version each credit of the day was last priced under against the notice; one, but for a day whose credits were
     * last priced under different versions): their rate changes in order, each text once, cut to the column.
     */
    static String changeSummary(Collection<LateNoticeComparison.Result> comparisons, LocalDate from) {
        String rates = comparisons.stream()
                .flatMap(comparison -> comparison.rateChanges().stream())
                .map(c -> c.name() + " " + ArrearsCalculator.ratePercent(c.oldRatePercent()) + " → "
                        + ArrearsCalculator.ratePercent(c.newRatePercent()))
                .distinct()
                .collect(Collectors.joining("; "));
        return cut("Arrears: " + rates + " from " + PayText.date(from));
    }

    /** A header text as its column keeps it: whole when it fits, else cut, the last character "…". */
    private static String cut(String text) {
        if (text.length() <= HEADER_TEXT_MAX_LENGTH) {
            return text;
        }
        return text.substring(0, HEADER_TEXT_MAX_LENGTH - 1) + "…";
    }

    /**
     * What one pass did.
     *
     * @param status            the notice's state after the pass (PENDING, DONE or NOT_AUTOMATIC); {@code null} when
     *                          the version isn't a live late notice (nothing was written)
     * @param daysPosted        the days an arrears header was posted for
     * @param creditsPosted     the arrears correction credits posted
     * @param linesNotAutomatic the rows (or whole credits) flagged for staff to settle by hand
     * @param daysFailed        the days that failed (they are looked at again by the next pass)
     */
    public record LateNoticeRunResult(LateNoticeArrearsStatus status, int daysPosted, int creditsPosted,
                                      int linesNotAutomatic, int daysFailed) {

        /** A version that isn't a live late notice: nothing done, nothing written. */
        static final LateNoticeRunResult NOT_A_LIVE_LATE_NOTICE = new LateNoticeRunResult(null, 0, 0, 0, 0);

        /** A notice payroll had already finished with: nothing done. */
        static LateNoticeRunResult finished(LateNoticeArrearsStatus status) {
            return new LateNoticeRunResult(status, 0, 0, 0, 0);
        }
    }

    /** A pass's running counts. */
    private record Counts(int daysPosted, int creditsPosted, int linesNotAutomatic, int daysFailed) {

        static final Counts NONE = new Counts(0, 0, 0, 0);
        static final Counts FAILED_DAY = new Counts(0, 0, 0, 1);

        Counts plus(Counts other) {
            return new Counts(daysPosted + other.daysPosted, creditsPosted + other.creditsPosted,
                    linesNotAutomatic + other.linesNotAutomatic, daysFailed + other.daysFailed);
        }

        /** E.g. {@code 12 day(s) posted (14 credit(s)), 1 line(s) not automatic, 0 failed.} */
        String summary() {
            return daysPosted + " day(s) posted (" + creditsPosted + " credit(s)), " + linesNotAutomatic
                    + " line(s) not automatic, " + daysFailed + " failed.";
        }
    }
}
