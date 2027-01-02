package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.CreditCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionChangeCalculator.Change;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionChangeCalculator.Worked;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Deltas;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsPoster.ArrearsDayRequest;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsPoster.ArrearsDayResult;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.ReadCommittedGuard;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Posts one day's arrears for a late government notice (step 2a-3, plan §18 AS-22, AT-1 to AT-6): works out what the
 * notice gives each original credit of the day ({@link ArrearsCalculator}), then posts the arrears through the
 * correction's own month rule, ceiling cut and money state ({@link CorrectionChangeCalculator}) and posting
 * ({@link CorrectionCreditStore}), over the notice's rows ({@link ArrearsRows}), so the arrears and an attendance
 * correction never differ on those rules. A credit whose arrears can't be worked out automatically gets an
 * {@code ARREARS_NOT_AUTOMATIC} anomaly instead.
 *
 * <p>Split out of {@link PayrollCorrectionServiceImpl} as a pure move (plan {@code docs/payroll-redesign-plan.md} §18
 * BC-10): the service's {@link PayrollCorrectionServiceImpl#postArrearsDay} opens the day's transaction and hands the
 * day here. Not a bean: the service builds it over the beans it already has, so its constructor doesn't change. It
 * keeps no state between calls.</p>
 */
final class ArrearsDayPoster {

    // The service's logger, so the arrears' log lines keep the logger name they had before the split (BC-10 is a pure
    // move).
    private static final Logger log = LoggerFactory.getLogger(PayrollCorrectionServiceImpl.class);

    private final PayrollCreditRepository credits;
    private final PayrollCorrectionRepository corrections;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final PayrollAnomalyRepository anomalies;
    private final MonthNetCheck monthNetCheck;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final StatutoryVersionReader versionReader;
    private final CorrectionCreditStore creditStore;
    private final CorrectionChangeCalculator changeCalculator;

    ArrearsDayPoster(PayrollCreditRepository credits, PayrollCorrectionRepository corrections,
                     PayrollCreditStatutoryRepository statutoryLines, PayrollAnomalyRepository anomalies,
                     MonthNetCheck monthNetCheck, ObjectMapper objectMapper, Clock clock,
                     StatutoryVersionReader versionReader, CorrectionCreditStore creditStore,
                     CorrectionChangeCalculator changeCalculator) {
        this.credits = credits;
        this.corrections = corrections;
        this.statutoryLines = statutoryLines;
        this.anomalies = anomalies;
        this.monthNetCheck = monthNetCheck;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.versionReader = versionReader;
        this.creditStore = creditStore;
        this.changeCalculator = changeCalculator;
    }

    /**
     * Posts one day's arrears for a late government notice (plan §18 AS-22, AT-1 to AT-6), in the caller's transaction:
     * the REQUIRES_NEW one {@link PayrollCorrectionServiceImpl#postArrearsDay} opens.
     *
     * <ol>
     *   <li>Under the assignment's lock (the lock order's first lock), a day whose arrears header for the notice exists
     *       is answered "already posted": a re-run, or a second run at the same moment, writes nothing (AT-6).</li>
     *   <li>The day's chain, read again under the lock. Every original credit that isn't forfeited is looked at, a
     *       festival work credit too (arrears don't run the engine); a forfeited one gets none (AT-4).</li>
     *   <li>Per original: the versions its day was last priced under (plan §18 AT-1). When the notice's category isn't
     *       among them (it didn't apply to the credit) or is already at the notice, nothing is due. Else the notice is
     *       compared with the version it replaces there, and {@link ArrearsCalculator} works out each changed row's
     *       arrears, or flags the credit when any of those rows isn't a plain line or more than rates changed: then no
     *       row of it gets arrears (AT-2). A credit whose saved calculation can't be read, or names no version of the
     *       category it has lines of, is flagged too instead of failing the day, since every pass would fail on it
     *       again.</li>
     *   <li>The arrears go through the correction's own month rule, exit check, ceiling cut and money state (steps 4 to
     *       6 of the class Javadoc) over the notice's rows, with no deductions check (AT-12), and are posted under one
     *       arrears header (source LATE_NOTICE, fingerprinted like a correction) as one CORRECTION credit per original,
     *       with ARREARS lines (base 0). The header's change summary names the rates the day's arrears are worked out
     *       from: the version each credit was last priced under against the notice.</li>
     *   <li>Each flagged credit gets an {@code ARREARS_NOT_AUTOMATIC} anomaly naming the notice, unless the notice
     *       flagged it already, resolved or not. A day with nothing posted gets no header, so a later pass of a notice
     *       still pending looks at it again, and raises nothing new.</li>
     *   <li>Last, each month a payable arrears credit went into is checked for a net below zero (AS-62).</li>
     * </ol>
     *
     * @throws IllegalStateException inside a REPEATABLE READ or SERIALIZABLE transaction
     */
    ArrearsDayResult postArrearsDay(ArrearsDayRequest request) {
        Objects.requireNonNull(request, "request");
        ReadCommittedGuard.requireAtMostReadCommitted("A late notice's arrears");
        UUID versionId = request.versionId();
        UUID assignmentId = request.assignmentId();
        LocalDate date = request.date();

        // 1. The assignment lock, then the notice's record of the day.
        credits.lockAssignment(PayrollCreditService.lockKey(assignmentId));
        if (corrections.existsByStatutoryCategoryVersionIdAndVacancyApplicationIdAndCreditDate(versionId,
                assignmentId, date)) {
            return ArrearsDayResult.ALREADY_POSTED;
        }

        // 2. The day's chain and its lines.
        List<PayrollCredit> chain = creditStore.dayChain(assignmentId, date, true);
        List<PayrollCredit> originals = chain.stream()
                .filter(c -> !c.isCorrection() && c.getStatus() != PayrollCreditStatus.FORFEITED)
                .sorted(CorrectionChangeCalculator.PROCESSING_ORDER)
                .toList();
        if (originals.isEmpty()) {
            return new ArrearsDayResult(false, null, 0, 0);
        }
        Map<UUID, List<PayrollCredit>> correctionsOf = CorrectionCreditStore.correctionsOf(chain);
        Map<UUID, List<PayrollCreditStatutory>> statutoryOf = new HashMap<>();
        statutoryLines.findByPayrollCreditIdIn(chain.stream().map(PayrollCredit::getId).toList()).forEach(line ->
                statutoryOf.computeIfAbsent(line.getPayrollCreditId(), k -> new ArrayList<>()).add(line));

        // 3. Per original: what the notice gives it.
        StatutoryVersionReader.LateNotice notice = request.notice();
        StatutoryVersionView noticeView = notice.version();
        VacancyPayQuote.StatutoryVersionUsed noticeVersion = new VacancyPayQuote.StatutoryVersionUsed(
                notice.categoryId(), notice.categoryCode(), notice.categoryName(), noticeView.id(),
                noticeView.effectiveFrom());
        LocalDate savedOn = ArrearsCalculator.savedOn(noticeView);
        Map<UUID, StatutoryVersionView> views = new HashMap<>(request.knownVersions());
        Map<UUID, LateNoticeComparison.Result> comparisons = new HashMap<>();
        Map<UUID, LateNoticeComparison.Result> usedComparisons = new LinkedHashMap<>();
        List<Worked> worked = new ArrayList<>();
        List<Flagged> flagged = new ArrayList<>();
        Map<UUID, Set<UUID>> rowsWithLines = new HashMap<>();
        Map<UUID, List<VacancyPayQuote.StatutoryVersionUsed>> targetVersions = new HashMap<>();
        for (PayrollCredit original : originals) {
            List<PayrollCredit> itsCorrections = correctionsOf.getOrDefault(original.getId(), List.of());
            List<PayrollCreditStatutory> chainLines = new ArrayList<>(statutoryOf.getOrDefault(original.getId(),
                    List.of()));
            itsCorrections.forEach(c -> chainLines.addAll(statutoryOf.getOrDefault(c.getId(), List.of())));
            List<VacancyPayQuote.StatutoryVersionUsed> lastPriced = lastPricedOrNull(original, itsCorrections);
            VacancyPayQuote.StatutoryVersionUsed replaced = lastPriced == null ? null : lastPriced.stream()
                    .filter(v -> notice.categoryId().equals(v.categoryId()))
                    .findFirst()
                    .orElse(null);
            if (lastPriced == null || (replaced == null && chainLines.stream()
                    .anyMatch(l -> request.targetRowsByComponent().containsKey(l.getStatutoryComponentId())))) {
                // What it saved can't be read, or names no version of a category it has lines of: every pass would
                // fail on it again, so staff settle it by hand (AT-2).
                flagged.add(new Flagged(original, List.of(ArrearsCalculator.NotAutomatic.unreadable())));
                continue;
            }
            if (replaced == null || replaced.versionId().equals(versionId)) {
                continue;
            }
            if (replaced.effectiveFrom() != null && replaced.effectiveFrom().isAfter(noticeView.effectiveFrom())) {
                // A version dated after the notice is the day's law now (saved while this pass ran, with its arrears
                // already posted): the notice no longer applies to the day, so it owes nothing.
                continue;
            }
            LateNoticeComparison.Result comparison = comparisons.get(replaced.versionId());
            if (comparison == null) {
                StatutoryVersionView replacedView = view(replaced.versionId(), views);
                if (replacedView == null) {
                    log.error("Credit {} was priced under statutory version {}, which doesn't exist, so it gets no"
                            + " arrears for late notice {}", original.getId(), replaced.versionId(), versionId);
                    flagged.add(new Flagged(original, List.of(ArrearsCalculator.NotAutomatic.unreadable())));
                    continue;
                }
                comparison = LateNoticeComparison.compare(replacedView, noticeView);
                comparisons.put(replaced.versionId(), comparison);
            }
            ArrearsCalculator.Outcome outcome = ArrearsCalculator.forOriginal(chainLines,
                    creditStore.limitedOf(original, itsCorrections), lastPriced, comparison, noticeVersion, savedOn);
            if (!outcome.notAutomatic().isEmpty()) {
                flagged.add(new Flagged(original, outcome.notAutomatic()));
            }
            if (!outcome.lines().isEmpty()) {
                Map<UUID, String> notes = new LinkedHashMap<>();
                outcome.lines().forEach(line -> notes.put(line.delta().statutoryComponentId(), line.note()));
                worked.add(new Worked(original, null, null, new Deltas(List.of(), outcome.deltas(),
                        CorrectionDeltas.money(BigDecimal.ZERO)), null, notes));
                usedComparisons.putIfAbsent(replaced.versionId(), comparison);
                Set<UUID> withLines = new HashSet<>();
                chainLines.forEach(line -> withLines.add(line.getStatutoryComponentId()));
                rowsWithLines.put(original.getId(), withLines);
                targetVersions.put(original.getId(), outcome.targetVersions());
            }
        }

        // 4. The arrears' months, ceilings and money state, with the correction's own rules: the exit marker, then the
        //    month locks ascending, then the running totals (the lock order).
        UUID headerId = null;
        List<PayrollCredit> posted = new ArrayList<>();
        BigDecimal workerChange = CorrectionDeltas.money(BigDecimal.ZERO);
        BigDecimal companyChange = CorrectionDeltas.money(BigDecimal.ZERO);
        if (!worked.isEmpty()) {
            PayrollCredit first = originals.getFirst();
            boolean exitReleased = first.getVacancyType() == PayStructureType.SALARY
                    && creditStore.exitReleased(assignmentId, date, true);
            ArrearsRows rows = new ArrearsRows(request.targetRowsByComponent(), rowsWithLines, targetVersions);
            List<Change> changes = changeCalculator.changes(first.getCompanyId(), first.getWorkerId(), assignmentId,
                    worked, rows, exitReleased, true);
            List<CreditCorrection> changeViews = changes.stream().map(Change::view).toList();
            PayrollCorrection header = corrections.save(PayrollCorrection.forLateNotice(versionId, assignmentId,
                    date, request.reason(),
                    LateNoticeArrearsServiceImpl.changeSummary(usedComparisons.values(), noticeView.effectiveFrom()),
                    CorrectionDeltas.fingerprint(assignmentId, date, changeViews)));
            headerId = header.getId();
            Instant at = clock.instant();
            for (Change change : changes) {
                posted.add(creditStore.post(change, headerId, exitReleased, null, at));
            }
            for (CreditCorrection view : changeViews) {
                workerChange = workerChange.add(view.workerStatutoryChange());
                companyChange = companyChange.add(view.companyStatutoryChange());
            }
        }

        // 5. The credits whose arrears staff settle by hand, once each.
        int linesNotAutomatic = raiseNotAutomatic(flagged, notice, savedOn);

        // 6. Each month a payable arrears credit went into (AS-62): the last step, after every lock.
        if (!posted.isEmpty()) {
            monthNetCheck.checkPosted(posted);
            log.info("Late notice {} arrears {} posted for assignment {} on {}: {} correction credit(s), worker"
                            + " statutory change {}, company statutory change {}, {} line(s) not automatic",
                    versionId, headerId, assignmentId, date, posted.size(), workerChange.toPlainString(),
                    companyChange.toPlainString(), linesNotAutomatic);
        }
        return new ArrearsDayResult(false, headerId, posted.size(), linesNotAutomatic);
    }

    /**
     * The versions an original's day was last priced under ({@link CreditReplayLoader#lastPricedVersions}), or
     * {@code null} when what it saved can't be read (its snapshot or its latest correction's; logged by the reader):
     * the caller flags the credit instead of failing the day.
     */
    private List<VacancyPayQuote.StatutoryVersionUsed> lastPricedOrNull(PayrollCredit original,
                                                                        List<PayrollCredit> itsCorrections) {
        try {
            return CreditReplayLoader.lastPricedVersions(objectMapper, original, paidUnder(original), itsCorrections);
        } catch (BusinessRuleException e) {
            return null;
        }
    }

    /** The statutory versions an original credit was paid under (its snapshot's); one without them gets no arrears. */
    private List<VacancyPayQuote.StatutoryVersionUsed> paidUnder(PayrollCredit original) {
        CreditSnapshot snapshot = CreditReplayLoader.readSnapshot(objectMapper, original);
        if (snapshot == null || snapshot.statutoryVersions() == null) {
            log.error("Credit {} has a snapshot without its statutory versions, so it gets no arrears",
                    original.getId());
            throw CreditReplayLoader.cannotReproduce(original);
        }
        return snapshot.statutoryVersions();
    }

    /**
     * A statutory version with its rows: from the ones the pass already read, else read once for this day;
     * {@code null} when it doesn't exist.
     */
    private StatutoryVersionView view(UUID versionId, Map<UUID, StatutoryVersionView> views) {
        StatutoryVersionView known = views.get(versionId);
        if (known != null) {
            return known;
        }
        StatutoryVersionView read = versionReader.version(versionId)
                .map(StatutoryVersionReader.LateNotice::version)
                .orElse(null);
        if (read != null) {
            views.put(versionId, read);
        }
        return read;
    }

    /**
     * Raises {@code ARREARS_NOT_AUTOMATIC} on each flagged original credit (plan §18 AT-2), naming the notice, unless the
     * notice flagged it already, resolved or not: the notice's later passes (the nightly one that looks at its days once
     * more, or a re-run after a failed day) never raise again what staff already settled. Another notice flags it on its
     * own.
     *
     * @return the rows (or whole credits) flagged
     */
    private int raiseNotAutomatic(List<Flagged> flagged, StatutoryVersionReader.LateNotice notice, LocalDate savedOn) {
        int lines = 0;
        Instant now = clock.instant();
        for (Flagged f : flagged) {
            lines += f.entries().size();
            PayrollCredit original = f.original();
            if (anomalies.existsByStatutoryCategoryVersionIdAndPayrollCreditId(notice.version().id(),
                    original.getId())) {
                continue;
            }
            anomalies.save(PayrollAnomaly.arrearsNotAutomatic(original.getWorkerId(), original.getCompanyId(),
                    original.getId(), notice.version().id(), now, CorrectionCreditStore.details(
                    ArrearsCalculator.notAutomaticDetails(f.entries(), notice.categoryName(),
                            notice.version().effectiveFrom(), savedOn))));
        }
        return lines;
    }

    // =================================================================================================================
    // Value types
    // =================================================================================================================

    /** An original credit whose arrears (some rows, or all) weren't worked out automatically (plan §18 AT-2). */
    private record Flagged(PayrollCredit original, List<ArrearsCalculator.NotAutomatic> entries) {
    }

    /**
     * The rows a late notice's arrears are posted on (plan §18 AT-3): the notice's own rows. A row with a monthly wage
     * ceiling that the credit's chain has a line for is capped (AS-20) at the notice's ceiling and rate; every line
     * names the notice's rate row; each correction saves the versions the day is priced under from now on.
     *
     * @param targetRows     the notice's rows, by statutory component
     * @param rowsWithLines  per original, the statutory components its chain has a line for
     * @param targetVersions per original, the versions its arrears correction is priced under
     */
    private record ArrearsRows(Map<UUID, StatutoryRowView> targetRows, Map<UUID, Set<UUID>> rowsWithLines,
                               Map<UUID, List<VacancyPayQuote.StatutoryVersionUsed>> targetVersions)
            implements CorrectionRows {

        @Override
        public List<UUID> cappedRowIds(PayrollCredit original) {
            Set<UUID> withLines = rowsWithLines.getOrDefault(original.getId(), Set.of());
            return targetRows.values().stream()
                    .filter(r -> r.active() && r.wageCeiling() != null && r.wageCeiling().signum() > 0
                            && withLines.contains(r.componentId()))
                    .map(StatutoryRowView::componentId)
                    .sorted(Comparator.comparing(UUID::toString))
                    .toList();
        }

        @Override
        public BigDecimal monthlyCap(PayrollCredit original, UUID statutoryComponentId) {
            StatutoryRowView row = row(statutoryComponentId);
            return PayCalculator.monthlyCap(row.wageCeiling(), row.ratePercent());
        }

        @Override
        public String rowName(PayrollCredit original, UUID statutoryComponentId) {
            return row(statutoryComponentId).name();
        }

        @Override
        public UUID rateIdOf(PayrollCredit original, UUID statutoryComponentId) {
            StatutoryRowView row = targetRows.get(statutoryComponentId);
            return row == null ? null : row.rateId();
        }

        @Override
        public List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions(PayrollCredit original) {
            List<VacancyPayQuote.StatutoryVersionUsed> versions = targetVersions.get(original.getId());
            if (versions == null) {
                throw new IllegalArgumentException("Credit " + original.getId() + " has no arrears here");
            }
            return versions;
        }

        private StatutoryRowView row(UUID statutoryComponentId) {
            StatutoryRowView row = targetRows.get(statutoryComponentId);
            if (row == null) {
                throw new IllegalStateException("Statutory component " + statutoryComponentId
                        + " isn't a row of the late notice");
            }
            return row;
        }
    }
}
