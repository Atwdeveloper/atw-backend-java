package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.CreditCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrectionCredit;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Capped;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Deltas;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.EarningDelta;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Posted;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.StatutoryDelta;
import in.anytimework.atwbackend.payroll.credit.application.CreditReplayLoader.ReplayRules;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository.PostedCreditRow;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitReleaseRepository;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.payroll.domain.ReadCommittedGuard;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Corrects credited days (plan §18 AS, step 2a-1; TRD TR-PAY-01, spec §0.4, §9.5): an approved change to a day already
 * credited is posted as new CORRECTION credits for the difference, never by changing a saved credit. Kept apart from
 * {@link PayrollCreditService} (which makes the credits) so neither grows into one large class; both share its
 * package's helpers ({@link PayrollMonths}, {@link RunningTotals}, {@link CreditDeductions}).
 *
 * <p><b>The flow</b> (shared by the preview and the posting; only the posting locks and writes):</p>
 * <ol>
 *   <li>The day's chain: its original credits and their corrections so far. A forfeited original is never corrected
 *       (Q7); the credit types the corrected facts give the day that it has no original of are left to the normal
 *       crediting (listed in the preview).</li>
 *   <li>The reproduce guard: each original is worked out again from what it saved, under the statutory law it was paid
 *       under, and must give back exactly the saved credit (TR-CC-03), else nothing is corrected.</li>
 *   <li>What the day should pay for each original's type (the original's saved inputs with the corrected facts: Q4, the
 *       pay rate stays the original's), under the statutory law the day was last priced under (plan §18 AT-7: the
 *       original's, or a late notice's whose arrears were posted), minus what is already posted for it, line by
 *       line.</li>
 *   <li>The month each change is paid in (Q1): the original's payroll month while it isn't released, else the first
 *       later month that isn't.</li>
 *   <li>The monthly wage ceilings (Q12, the CA's interim rule, in {@link CorrectionDeltas#cap}), counted in the month
 *       the change is paid in.</li>
 *   <li>The money state by the start rule (AR-3): HELD with a HELD original; else RELEASED at once for Daily, Hourly
 *       and Piece Rate (a negative amount too: Q2, "to recover"); for Salary RELEASED at the exit when the exit marker
 *       covers the day, else PENDING.</li>
 * </ol>
 *
 * <p><b>Late-notice arrears</b> (step 2a-3, plan §18 AS-22, AT-1 to AT-6; {@link #postArrearsDay}): when a late
 * government notice changes a rate from a date already paid, each credit of those dates gets a CORRECTION credit for
 * the difference on the base it already used ({@link ArrearsCalculator}). The arrears go through steps 4 to 6 exactly
 * as a correction does (the same private methods, over the notice's rows: {@link CorrectionRows}), so the two never
 * differ on the month, ceiling or money-state rules.</p>
 *
 * <p><b>Lock order</b> (the same as every payroll writer's, see {@link PayrollCreditService}): the assignment's
 * advisory lock -> its exit marker (read) -> the shared lock of each month a change is paid in, ascending -> the
 * running totals of those months, ascending. The preview takes none of them. The posting's last step checks each month
 * it posted into for a net below zero ({@link MonthNetCheck}, plan §18 AS-62), which reads a sum and writes only
 * anomaly rows: no lock of its own.</p>
 */
@Service
class PayrollCorrectionServiceImpl implements PayrollCorrectionService, LateNoticeArrearsPoster {

    private static final Logger log = LoggerFactory.getLogger(PayrollCorrectionServiceImpl.class);

    /** A day's credit types in posting order: the day's own credit before its Extra Pay credits. */
    private static final List<CreditType> TYPE_ORDER = List.of(CreditType.DAY, CreditType.SALARY_DAY,
            CreditType.WEEK_OFF_WORK, CreditType.OVERTIME, CreditType.FESTIVAL_WORK);
    /**
     * The order a day's originals are corrected in: by payroll month first, so the months the changes are paid in come
     * out non-decreasing and their locks are taken ascending; then by type; then by id, so the order (and with it the
     * fingerprint) never depends on how the database returned the rows.
     */
    private static final Comparator<PayrollCredit> PROCESSING_ORDER = Comparator
            .comparing(PayrollCredit::getPayrollYearMonth)
            .thenComparingInt((PayrollCredit c) -> TYPE_ORDER.indexOf(c.getCreditType()))
            .thenComparing(c -> c.getId().toString());
    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    private final PayrollCreditRepository credits;
    private final PayrollCreditEarningRepository earnings;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final PayrollCorrectionRepository corrections;
    private final PayrollExitReleaseRepository exitReleases;
    private final PayrollAnomalyRepository anomalies;
    private final MonthNetCheck monthNetCheck;
    private final CreditReplayLoader replayLoader;
    private final PayrollMonths payrollMonths;
    private final RunningTotals runningTotals;
    private final CreditDeductions deductions;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final Clock clock;
    private final StatutoryVersionReader versionReader;
    private final ReleasedPayWatch releasedPay;

    PayrollCorrectionServiceImpl(PayrollCreditRepository credits, PayrollCreditEarningRepository earnings,
                                 PayrollCreditStatutoryRepository statutoryLines,
                                 PayrollCorrectionRepository corrections, PayrollExitReleaseRepository exitReleases,
                                 PayrollAnomalyRepository anomalies, MonthNetCheck monthNetCheck,
                                 CreditReplayLoader replayLoader, PayrollMonths payrollMonths,
                                 RunningTotals runningTotals, CreditDeductions deductions, ObjectMapper objectMapper,
                                 EntityManager entityManager, Clock clock, StatutoryVersionReader versionReader,
                                 ReleasedPayWatch releasedPay) {
        this.credits = credits;
        this.earnings = earnings;
        this.statutoryLines = statutoryLines;
        this.corrections = corrections;
        this.exitReleases = exitReleases;
        this.anomalies = anomalies;
        this.monthNetCheck = monthNetCheck;
        this.replayLoader = replayLoader;
        this.payrollMonths = payrollMonths;
        this.runningTotals = runningTotals;
        this.deductions = deductions;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.clock = clock;
        this.versionReader = versionReader;
        this.releasedPay = releasedPay;
    }

    /**
     * What correcting the day would post, worked out exactly as {@link #correctDay} does, but without any lock or
     * write: the months are found without their locks ({@link PayrollMonths#findUnreleasedMonth}), the running totals
     * are only read ({@link RunningTotals#peek}) and the exit marker is read plainly. So it may differ from what is
     * posted later, which the fingerprint catches.
     *
     * @throws BusinessRuleException    when the day has no credit, its pay terms changed after it was paid, a category
     *                                  started or stopped applying to it since, a saved credit can't be worked out
     *                                  again exactly, or the corrected facts can't be worked out
     * @throws IllegalArgumentException for corrected facts that can't happen, or that belong to another worker,
     *                                  company or vacancy type than the day's credits
     */
    @Override
    @Transactional(readOnly = true)
    public CorrectionPreview previewCorrection(PayrollIngestionRequest corrected) {
        Objects.requireNonNull(corrected, "corrected");
        CorrectionPreview preview = compute(corrected, false).preview();
        // Wallet slice 3: what it does to the money the worker can withdraw (a warning only; the posting checks again).
        return preview.withBalanceImpact(releasedPay.impactOfCorrection(corrected.workerId(), preview));
    }

    /**
     * Posts the correction: under the assignment's lock, works the correction out again with every lock taken (lock
     * order: the assignment lock -> the exit marker -> the month locks ascending -> the running totals ascending),
     * checks it is still exactly what was reviewed and that it keeps the worker's wallet balance at zero or more
     * (wallet slice 3, the wallet's lock last), then saves the header (with the change summary, plan §18 AS-61),
     * the correction credits with their lines, the running-total changes and the anomalies, and last checks each month
     * it posted into for a net below zero (plan §18 AS-62), all in the caller's transaction.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ApplicationException 422
     *                                  {@code CORRECTION_MAKES_BALANCE_NEGATIVE} when the changes that start RELEASED
     *                                  would take the worker's wallet balance below zero (or further below it)
     * @throws IllegalStateException    inside a REPEATABLE READ or SERIALIZABLE transaction (before any lock)
     * @throws IllegalArgumentException for an invalid meta (checked before any lock), an approval already posted for
     *                                  another day, or corrected facts that can't happen or don't belong to the day's
     *                                  credits
     * @throws ConflictException        when what would be posted no longer has the reviewed fingerprint
     * @throws BusinessRuleException    as {@link #previewCorrection}
     */
    @Override
    @Transactional
    public CorrectionResult correctDay(PayrollIngestionRequest corrected, CorrectionMeta meta) {
        Objects.requireNonNull(corrected, "corrected");
        Objects.requireNonNull(meta, "meta");
        ReadCommittedGuard.requireAtMostReadCommitted("A correction");
        UUID assignmentId = corrected.vacancyApplicationId();
        LocalDate date = corrected.day().date();
        // Built before any lock: it checks the reason, the fingerprint's shape and the self-approval, so a bad request
        // never waits for a lock. Saved only once everything below passes.
        PayrollCorrection header = PayrollCorrection.forAttendance(meta.attendanceApprovalId(), assignmentId, date,
                meta.reason(), meta.requestedByAdminId(), meta.approvedByAdminId(), meta.selfApproved(),
                meta.expectedFingerprint(), meta.changeSummary());

        // The assignment lock: one writer of the day at a time, so a repeat of this approval (a retry, or two requests
        // at once) finds the first posting once it committed, and two corrections of a day never both post against
        // the same "already posted".
        credits.lockAssignment(PayrollCreditService.lockKey(assignmentId));
        Optional<PayrollCorrection> earlier = corrections.findByAttendanceApprovalId(meta.attendanceApprovalId());
        if (earlier.isPresent()) {
            return alreadyPosted(earlier.get(), assignmentId, date);
        }

        Computed computed = compute(corrected, true);
        CorrectionPreview preview = computed.preview();
        if (!preview.fingerprint().equals(meta.expectedFingerprint())) {
            log.info("Correction of assignment {} on {} for approval {} refused: the amounts changed since the preview",
                    assignmentId, date, meta.attendanceApprovalId());
            throw new ConflictException("The amounts changed since they were reviewed (the month was released, or"
                    + " another change reached this day). Review the correction again.");
        }
        // Wallet slice 3: refused (422 CORRECTION_MAKES_BALANCE_NEGATIVE) when it would take the worker below zero.
        // The wallet's lock is taken here, after every payroll lock, and held until the commit, so a withdrawal can't
        // pass at the same moment. Nothing is saved yet.
        releasedPay.requireCorrectionKeepsBalance(corrected.workerId(), preview);

        PayrollCorrection saved = corrections.save(header);
        // One moment for all the changes: a correction that starts RELEASED is released at it.
        Instant at = clock.instant();
        List<PayrollCredit> posted = new ArrayList<>();
        for (Change change : computed.changes()) {
            posted.add(post(change, saved.getId(), computed.exitReleased(), corrected.day(), at));
        }
        // Each month a payable change went into (AS-62), oldest first: the last step, after every lock. A HELD change
        // isn't in the month's payable net until its release, which checks the month then.
        monthNetCheck.checkPosted(posted);
        List<UUID> ids = posted.stream().map(PayrollCredit::getId).toList();
        log.info("Correction {} of assignment {} on {} posted for approval {}: {} correction credit(s), gross change"
                        + " {}, net change {}", saved.getId(), assignmentId, date, meta.attendanceApprovalId(),
                ids.size(), preview.grossChange().toPlainString(), preview.netChange().toPlainString());
        return new CorrectionResult(saved.getId(), false, ids, preview);
    }

    /**
     * The corrections posted for these attendance approvals (plan §18 AS-58), read back in two queries whatever their
     * number: the headers, then their credits with the type of the credit each corrects (joined in the same query).
     * Each correction's gross and net change are the sums over its credits; a credit is "to recover" when it is
     * RELEASED and takes money back (AS-65). An approval with no posted correction is left out.
     */
    @Override
    @Transactional(readOnly = true)
    public Map<UUID, PostedCorrection> findPosted(Collection<UUID> attendanceApprovalIds) {
        Objects.requireNonNull(attendanceApprovalIds, "attendanceApprovalIds");
        Set<UUID> approvalIds = new LinkedHashSet<>(attendanceApprovalIds);
        approvalIds.remove(null);
        if (approvalIds.isEmpty()) {
            return Map.of();
        }
        List<PayrollCorrection> headers = corrections.findByAttendanceApprovalIdIn(approvalIds);
        if (headers.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<PostedCorrectionCredit>> creditsByHeader = new HashMap<>();
        for (PostedCreditRow row : corrections.findPostedCredits(headers.stream().map(PayrollCorrection::getId)
                .toList())) {
            creditsByHeader.computeIfAbsent(row.getPayrollCorrectionId(), k -> new ArrayList<>())
                    .add(PostedCorrectionCredit.of(row.getCreditId(), row.getCorrectsCreditId(),
                            row.getCorrectedCreditType(), YearMonth.from(row.getPayrollMonth()), row.getStatus(),
                            row.getReleaseKind(), row.getGrossAmount(), row.getNetAmount()));
        }
        Map<UUID, PostedCorrection> posted = new LinkedHashMap<>();
        for (PayrollCorrection header : headers) {
            posted.put(header.getAttendanceApprovalId(), PostedCorrection.of(header.getId(),
                    header.getAttendanceApprovalId(), header.getCreatedAt(), header.isSelfApproved(),
                    header.getChangeSummary(), creditsByHeader.getOrDefault(header.getId(), List.of())));
        }
        return posted;
    }

    /**
     * The answer to a repeat: the first posting's header and credits; nothing is written. An approval belongs to one
     * day, so a header of another day means the caller mixed up its requests.
     */
    private CorrectionResult alreadyPosted(PayrollCorrection header, UUID assignmentId, LocalDate date) {
        if (!header.getVacancyApplicationId().equals(assignmentId) || !header.getCreditDate().equals(date)) {
            throw new IllegalArgumentException("Attendance approval " + header.getAttendanceApprovalId()
                    + " was already posted as a correction of another day");
        }
        List<UUID> ids = credits.findDayChain(assignmentId, date).stream()
                .filter(c -> header.getId().equals(c.getPayrollCorrectionId()))
                .map(PayrollCredit::getId)
                .toList();
        return new CorrectionResult(header.getId(), true, ids, null);
    }

    // =================================================================================================================
    // Late-notice arrears (step 2a-3)
    // =================================================================================================================

    /**
     * Posts one day's arrears for a late government notice (plan §18 AS-22, AT-1 to AT-6), in a transaction of its own
     * (REQUIRES_NEW, the database's READ COMMITTED) committed before this returns, so a pass's days never wait on each
     * other and one failing day undoes only itself (AT-15).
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
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ArrearsDayResult postArrearsDay(ArrearsDayRequest request) {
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
        List<PayrollCredit> chain = dayChain(assignmentId, date, true);
        List<PayrollCredit> originals = chain.stream()
                .filter(c -> !c.isCorrection() && c.getStatus() != PayrollCreditStatus.FORFEITED)
                .sorted(PROCESSING_ORDER)
                .toList();
        if (originals.isEmpty()) {
            return new ArrearsDayResult(false, null, 0, 0);
        }
        Map<UUID, List<PayrollCredit>> correctionsOf = correctionsOf(chain);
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
                    limitedOf(original, itsCorrections), lastPriced, comparison, noticeVersion, savedOn);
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
                    && exitReleased(assignmentId, date, true);
            ArrearsRows rows = new ArrearsRows(request.targetRowsByComponent(), rowsWithLines, targetVersions);
            List<Change> changes = changes(first.getCompanyId(), first.getWorkerId(), assignmentId, worked, rows,
                    exitReleased, true);
            List<CreditCorrection> changeViews = changes.stream().map(Change::view).toList();
            PayrollCorrection header = corrections.save(PayrollCorrection.forLateNotice(versionId, assignmentId,
                    date, request.reason(),
                    LateNoticeArrearsServiceImpl.changeSummary(usedComparisons.values(), noticeView.effectiveFrom()),
                    CorrectionDeltas.fingerprint(assignmentId, date, changeViews)));
            headerId = header.getId();
            Instant at = clock.instant();
            for (Change change : changes) {
                posted.add(post(change, headerId, exitReleased, null, at));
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
                    original.getId(), notice.version().id(), now, details(ArrearsCalculator.notAutomaticDetails(
                    f.entries(), notice.categoryName(), notice.version().effectiveFrom(), savedOn))));
        }
        return lines;
    }

    // =================================================================================================================
    // Working a correction out (shared by the preview and the posting)
    // =================================================================================================================

    /**
     * Works the correction out; {@code locking} only in {@link #correctDay}, which already holds the assignment lock.
     * Every read below runs after it, in the lock order.
     */
    private Computed compute(PayrollIngestionRequest corrected, boolean locking) {
        // The corrected facts' credit types. It also refuses facts that can't happen, before anything is read.
        List<CreditType> planned = PayrollCreditService.plan(corrected);
        UUID assignmentId = corrected.vacancyApplicationId();
        LocalDate date = corrected.day().date();

        // 1. The day's chain: the originals, and the corrections of each (a forfeited correction counts for nothing:
        //    its money never reached the worker).
        List<PayrollCredit> chain = dayChain(assignmentId, date, locking);
        List<PayrollCredit> originals = chain.stream()
                .filter(c -> !c.isCorrection())
                .sorted(PROCESSING_ORDER)
                .toList();
        if (originals.isEmpty()) {
            throw new BusinessRuleException(PayText.date(date) + " has no credit for this assignment, so there is"
                    + " nothing to correct: enter the day normally.");
        }
        originals.forEach(original -> requireSameDay(original, corrected));
        Map<UUID, List<PayrollCredit>> correctionsOf = correctionsOf(chain);

        // 2. What is corrected: never a forfeited original (Q7: a correction never re-decides a trial).
        List<String> notCorrected = new ArrayList<>();
        List<PayrollCredit> toProcess = new ArrayList<>();
        for (PayrollCredit original : originals) {
            if (original.getStatus() == PayrollCreditStatus.FORFEITED) {
                notCorrected.add("The " + PayrollCreditService.label(original.getCreditType()) + " credit of "
                        + PayText.date(date) + " was forfeited (the unpaid trial wasn't passed), so it isn't"
                        + " corrected.");
            } else {
                toProcess.add(original);
            }
        }

        // 3. The types the corrected facts give the day that it has no original of: the normal crediting makes them.
        Set<CreditType> originalTypes = EnumSet.noneOf(CreditType.class);
        originals.forEach(original -> originalTypes.add(original.getCreditType()));
        // A day pays one of Week-off Work and Festival Work, never both (plan §18 AY-8): with an original of one, the
        // other is never new (normal crediting won't add it either), and the correction keeps the one the day was paid.
        boolean extraPaid = originalTypes.stream().anyMatch(PayrollCreditService::dayOffExtra);
        List<String> newCreditTypes = planned.stream()
                .filter(type -> !originalTypes.contains(type))
                .filter(type -> !(extraPaid && PayrollCreditService.dayOffExtra(type)))
                .map(Enum::name)
                .toList();
        if (toProcess.isEmpty()) {
            return new Computed(preview(corrected, List.of(), newCreditTypes, notCorrected), List.of(), false);
        }

        // 4. The chain's lines, in two queries; each original's laws: the one it was paid under, checked against its
        //    saved lines, and the one its day was last priced under (plan §18 AT-7).
        List<UUID> chainIds = chain.stream().map(PayrollCredit::getId).toList();
        Map<UUID, List<PayrollCreditEarning>> earningsOf = new HashMap<>();
        earnings.findByPayrollCreditIdIn(chainIds).forEach(line ->
                earningsOf.computeIfAbsent(line.getPayrollCreditId(), k -> new ArrayList<>()).add(line));
        Map<UUID, List<PayrollCreditStatutory>> statutoryOf = new HashMap<>();
        statutoryLines.findByPayrollCreditIdIn(chainIds).forEach(line ->
                statutoryOf.computeIfAbsent(line.getPayrollCreditId(), k -> new ArrayList<>()).add(line));
        ReplayRules rules = replayLoader.load(corrected, toProcess, correctionsOf);

        // 5. Whether the worker's exit already released the day (only Salary pay waits for an exit). Read under the
        //    assignment lock, the only lock the marker is written under, and before the month locks (the lock order).
        //    Refreshed when posting, like the chain: a marker the calling transaction already loaded may have widened.
        boolean exitReleased = corrected.vacancyType() == PayStructureType.SALARY
                && exitReleased(assignmentId, date, locking);

        // 6. Per original: the guard, what the day should pay, and the change against what is posted.
        List<Worked> worked = new ArrayList<>();
        for (PayrollCredit original : toProcess) {
            requireReproducible(original, rules, earningsOf.getOrDefault(original.getId(), List.of()),
                    statutoryOf.getOrDefault(original.getId(), List.of()));
            PayInput targetInput = planned.contains(original.getCreditType())
                    ? rules.correctedInput(original, corrected) : null;
            PayResult target = targetInput == null ? null : target(original, targetInput);
            Posted posted = posted(original, correctionsOf.getOrDefault(original.getId(), List.of()), earningsOf,
                    statutoryOf);
            Deltas deltas = CorrectionDeltas.between(target, posted);
            if (!deltas.isZero()) {
                CreditSnapshot.Facts targetFacts = targetInput == null ? null
                        : rules.targetFacts(original, targetInput, corrected);
                worked.add(new Worked(original, targetInput, target, deltas, targetFacts, null));
            }
        }

        // 7 and 8. The month each change is paid in, then each change in its month.
        List<Change> changes = changes(corrected.companyId(), corrected.workerId(), assignmentId, worked, rules,
                exitReleased, locking);
        List<CreditCorrection> views = changes.stream().map(Change::view).toList();
        return new Computed(preview(corrected, views, newCreditTypes, notCorrected), changes, exitReleased);
    }

    /**
     * The day's chain: its original credits and their corrections, by when they were made. Read again when
     * {@code locking} (posting, under the assignment lock): when the calling transaction already loaded these credits
     * (a preview a moment ago, say), the query hands back those instances as they were then, so a release or forfeit
     * that committed since would be missed and the fingerprint would match the old state.
     */
    private List<PayrollCredit> dayChain(UUID assignmentId, LocalDate date, boolean locking) {
        List<PayrollCredit> chain = credits.findDayChain(assignmentId, date);
        if (locking) {
            chain.forEach(entityManager::refresh);
        }
        return chain;
    }

    /**
     * The chain's correction credits that aren't forfeited (their money reached, or will reach, the worker), by
     * original.
     */
    private static Map<UUID, List<PayrollCredit>> correctionsOf(List<PayrollCredit> chain) {
        Map<UUID, List<PayrollCredit>> correctionsOf = new HashMap<>();
        for (PayrollCredit credit : chain) {
            if (credit.isCorrection() && credit.getStatus() != PayrollCreditStatus.FORFEITED) {
                correctionsOf.computeIfAbsent(credit.getCorrectsCreditId(), k -> new ArrayList<>()).add(credit);
            }
        }
        return correctionsOf;
    }

    /**
     * Whether the worker's exit marker covers the day (a Salary day's pay is then released at the exit). Refreshed when
     * {@code locking}, like the chain.
     */
    private boolean exitReleased(UUID assignmentId, LocalDate date, boolean locking) {
        return exitReleases.findByVacancyApplicationId(assignmentId).map(marker -> {
            if (locking) {
                entityManager.refresh(marker);
            }
            return marker.coversDay(date);
        }).orElse(false);
    }

    /**
     * Refuses a corrected day that isn't the credits' day: the running totals and anomalies are the request's worker's
     * and company's, and the start rule is the request's vacancy type, so they must be the credits' own.
     */
    private static void requireSameDay(PayrollCredit original, PayrollIngestionRequest corrected) {
        if (!original.getWorkerId().equals(corrected.workerId())
                || !original.getCompanyId().equals(corrected.companyId())
                || original.getVacancyType() != corrected.vacancyType()) {
            throw new IllegalArgumentException("The corrected day doesn't match the day's credits: credit "
                    + original.getId() + " is of another worker, company or vacancy type");
        }
    }

    /**
     * The reproduce guard (TR-CC-03): the original worked out again from exactly what it saved, under the law it was
     * paid under, must give back the saved credit. A difference means the change would be measured against another
     * calculation, so nothing is corrected; the differences go to the error log for the developers.
     */
    private static void requireReproducible(PayrollCredit original, ReplayRules rules,
                                            List<PayrollCreditEarning> savedEarnings,
                                            List<PayrollCreditStatutory> savedStatutory) {
        PayResult replay;
        try {
            replay = PayCalculator.calculate(rules.originalInput(original));
        } catch (IllegalArgumentException | NullPointerException e) {
            // The saved inputs don't make a valid engine input (a snapshot from an older shape, or damaged).
            log.error("Credit {} can't be worked out again from what it saved, so it isn't corrected", original.getId(),
                    e);
            throw CreditReplayLoader.cannotReproduce(original);
        }
        List<String> differences;
        if (replay.error() != null) {
            differences = List.of("the engine refused it: " + replay.error());
        } else if (replay.belowZero()) {
            differences = List.of("a pay line comes out below zero");
        } else {
            differences = CorrectionDeltas.sameAsSaved(replay, original, savedEarnings, savedStatutory,
                    componentId -> rules.originalRateIdOf(original, componentId));
        }
        if (!differences.isEmpty()) {
            log.error("Credit {} worked out again doesn't give back what it saved, so it isn't corrected: {}",
                    original.getId(), String.join("; ", differences));
            throw CreditReplayLoader.cannotReproduce(original);
        }
    }

    /** What the corrected day should pay for the original's type (the engine run of the corrected input). */
    private static PayResult target(PayrollCredit original, PayInput input) {
        PayResult result = PayCalculator.calculate(input);
        String what = "Can't work out the corrected " + PayrollCreditService.label(original.getCreditType())
                + " credit for " + PayText.date(original.getCreditDate()) + ": ";
        if (result.error() != null) {
            throw new BusinessRuleException(what + result.error());
        }
        if (result.belowZero()) {
            throw new BusinessRuleException(what
                    + "a pay line comes out below zero. Check the vacancy's Pay Structure.");
        }
        return result;
    }

    /**
     * What is already posted for one original: its own lines and top-up, plus those of its corrections so far, and the
     * parts of their statutory increases a ceiling cut ({@link #limitedOf}).
     */
    private Posted posted(PayrollCredit original, List<PayrollCredit> itsCorrections,
                          Map<UUID, List<PayrollCreditEarning>> earningsOf,
                          Map<UUID, List<PayrollCreditStatutory>> statutoryOf) {
        List<PayrollCreditEarning> postedEarnings = new ArrayList<>(earningsOf.getOrDefault(original.getId(),
                List.of()));
        List<PayrollCreditStatutory> postedStatutory = new ArrayList<>(statutoryOf.getOrDefault(original.getId(),
                List.of()));
        BigDecimal topUp = original.getMinWageTopUp();
        for (PayrollCredit correction : itsCorrections) {
            postedEarnings.addAll(earningsOf.getOrDefault(correction.getId(), List.of()));
            postedStatutory.addAll(statutoryOf.getOrDefault(correction.getId(), List.of()));
            topUp = topUp.add(correction.getMinWageTopUp());
        }
        return new Posted(postedEarnings, postedStatutory, topUp, limitedOf(original, itsCorrections));
    }

    /**
     * Per capped row, the parts of the original's corrections' statutory increases a monthly ceiling cut, summed (read
     * from their snapshots: never deducted, so a later decrease uses them up first). A correction snapshot that can't
     * be read stops the original being corrected again.
     */
    private Map<UUID, BigDecimal> limitedOf(PayrollCredit original, List<PayrollCredit> itsCorrections) {
        Map<UUID, BigDecimal> limited = new HashMap<>();
        for (PayrollCredit correction : itsCorrections) {
            CorrectionSnapshot snapshot = CreditReplayLoader.readCorrection(objectMapper, correction, original);
            if (snapshot.limitedChange() != null) {
                snapshot.limitedChange().forEach((componentId, change) -> limited.merge(componentId, change,
                        BigDecimal::add));
            }
        }
        return limited;
    }

    /**
     * Steps 7 and 8 of {@link #compute}, which the arrears share ({@link #postArrearsDay}): the month each change is
     * paid in, then month by month the ceilings' headroom and each change. {@code worked} is in processing order.
     */
    private List<Change> changes(UUID companyId, UUID workerId, UUID assignmentId, List<Worked> worked,
                                 CorrectionRows rows, boolean exitReleased, boolean locking) {
        // 7. The month each change is paid in (Q1, AJ-22). The originals are in payroll-month order, so walking from
        //    the later of the original's month and the previous change's month gives the same months as walking from
        //    each original's own (every month before a found one is released), and the month locks come out ascending.
        List<YearMonth> months = new ArrayList<>();
        YearMonth previous = null;
        for (Worked w : worked) {
            YearMonth from = w.original().getPayrollYearMonth();
            if (previous != null && from.isBefore(previous)) {
                from = previous;
            }
            YearMonth month;
            if (from.equals(previous)) {
                month = previous;
            } else if (locking) {
                month = payrollMonths.lockUnreleasedMonth(companyId, from);
            } else {
                month = payrollMonths.findUnreleasedMonth(companyId, from);
            }
            months.add(month);
            previous = month;
        }

        // 8. Month by month (ascending, after every month lock): the ceilings' headroom, then each change.
        List<Change> changes = new ArrayList<>();
        int start = 0;
        while (start < worked.size()) {
            YearMonth month = months.get(start);
            int end = start;
            while (end < worked.size() && months.get(end).equals(month)) {
                end++;
            }
            List<Worked> inMonth = worked.subList(start, end);
            MonthUse use = monthUse(workerId, assignmentId, month, inMonth, rows, locking);
            for (Worked w : inMonth) {
                changes.add(change(w, month, use, rows, exitReleased));
            }
            start = end;
        }
        return changes;
    }

    /**
     * One month's ceiling headroom. The running totals are locked when a payable change is paid in the month (its
     * lines will change them), else only read. The assignment's HELD credits of the month count too, netted with their
     * sign, for a HELD and a payable change alike (plan §18 AP-2, AS-36, as for a new credit): their release adds them
     * as saved, so they must still fit under the ceiling.
     */
    private MonthUse monthUse(UUID workerId, UUID assignmentId, YearMonth month, List<Worked> inMonth,
                              CorrectionRows rows, boolean locking) {
        Set<UUID> capped = new LinkedHashSet<>();
        inMonth.forEach(w -> capped.addAll(rows.cappedRowIds(w.original())));
        if (capped.isEmpty()) {
            return new MonthUse(null, new HashMap<>(), new HashMap<>());
        }
        boolean anyPayable = inMonth.stream().anyMatch(w -> !w.held());
        RunningTotals.Month totals = locking && anyPayable
                ? runningTotals.lock(workerId, month, capped)
                : runningTotals.peek(workerId, month, capped);
        Map<UUID, BigDecimal> held = PayrollCreditService.heldInPayrollMonth(statutoryLines, assignmentId, month,
                List.copyOf(capped));
        return new MonthUse(totals, new HashMap<>(totals.already()), new HashMap<>(held));
    }

    /**
     * One original's change in its month: the ceiling cut per capped row (in processing order, so two changes of the
     * month see each other), the statutory lines, the totals, the money state, and the warnings. Arrears lines are
     * ARREARS lines with the working as their note (plan §18 AT-3), and get no deductions check (AT-12).
     */
    private Change change(Worked w, YearMonth month, MonthUse use, CorrectionRows rows, boolean exitReleased) {
        PayrollCredit original = w.original();
        boolean held = w.held();
        LocalDate date = original.getCreditDate();
        List<UUID> cappedRows = rows.cappedRowIds(original);

        List<StatutoryLine> statutory = new ArrayList<>();
        Map<UUID, BigDecimal> limitedChange = new LinkedHashMap<>();
        List<RunningTotals.Month.Line> totalsLines = new ArrayList<>();
        List<String> cutNotes = new ArrayList<>();
        for (StatutoryDelta delta : w.deltas().statutory()) {
            UUID componentId = delta.statutoryComponentId();
            BigDecimal amount;
            BigDecimal notDeducted = CorrectionDeltas.money(BigDecimal.ZERO);
            String note = null;
            if (cappedRows.contains(componentId)) {
                BigDecimal monthlyCap = rows.monthlyCap(original, componentId);
                Capped capped = CorrectionDeltas.cap(delta.effectiveDelta(), delta.limitedSoFar(),
                        use.used(componentId), monthlyCap);
                amount = capped.lineAmount();
                use.take(componentId, amount, held);
                if (capped.limitedChange().signum() != 0) {
                    limitedChange.put(componentId, capped.limitedChange());
                }
                if (capped.limitedChange().signum() > 0) {
                    notDeducted = capped.limitedChange();
                    note = PayText.inr(notDeducted) + " not deducted: the worker's "
                            + rows.rowName(original, componentId) + " for " + month.format(MONTH_NAME)
                            + " is at its ceiling (" + PayText.inr(monthlyCap) + " a month)";
                    cutNotes.add(note);
                }
                if (!held && (delta.baseDelta().signum() != 0 || amount.signum() != 0)) {
                    totalsLines.add(new RunningTotals.Month.Line(componentId, delta.baseDelta(), amount));
                }
            } else {
                amount = delta.effectiveDelta();
            }
            if (delta.baseDelta().signum() != 0 || amount.signum() != 0) {
                StatutoryLineKind kind = w.arrears() ? StatutoryLineKind.ARREARS : StatutoryLineKind.CORRECTION;
                String lineNote = w.arrears() ? withCutNote(w.arrearsNotes().get(componentId), note) : note;
                statutory.add(new StatutoryLine(kind, componentId, rateIdFor(original, componentId, rows),
                        delta.paidBy(), delta.baseDelta(), amount, notDeducted, lineNote));
            }
        }

        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal fund = BigDecimal.ZERO;
        for (EarningDelta earning : w.deltas().earnings()) {
            gross = gross.add(earning.amount());
            if (earning.goesTo() == PayDestination.FUND) {
                fund = fund.add(earning.amount());
            }
        }
        BigDecimal worker = BigDecimal.ZERO;
        BigDecimal company = BigDecimal.ZERO;
        for (StatutoryLine line : statutory) {
            if (line.paidBy() == PaidBy.WORKER) {
                worker = worker.add(line.amount());
            } else {
                company = company.add(line.amount());
            }
        }
        BigDecimal topUp = w.deltas().minWageTopUp();
        // A correction takes and refunds no deductions (Q13), so its net is the same formula without them.
        BigDecimal net = gross.subtract(worker).subtract(fund);

        List<String> warnings = new ArrayList<>(cutNotes);
        // Arrears change no wages, so they leave the day's deductions as they were: no deductions check (AT-12).
        String wallWarning = w.arrears() ? null : wallWarning(original, w.target(), date);
        if (wallWarning != null) {
            warnings.add(wallWarning);
        }

        String status;
        String releaseKind;
        if (held) {
            status = PayrollCreditStatus.HELD.name();
            releaseKind = null;
        } else {
            // The start rule; never "with its month": a correction is only paid in a month that isn't released.
            Optional<ReleaseKind> kind = PayrollCredit.releaseKindFor(original.getVacancyType(), false, exitReleased);
            status = (kind.isPresent() ? PayrollCreditStatus.RELEASED : PayrollCreditStatus.PENDING).name();
            releaseKind = kind.map(Enum::name).orElse(null);
        }

        CreditCorrection view = new CreditCorrection(original.getId(), original.getCreditType().name(), month,
                status, releaseKind, CorrectionDeltas.money(gross), CorrectionDeltas.money(worker),
                CorrectionDeltas.money(company), CorrectionDeltas.money(fund), CorrectionDeltas.money(topUp),
                CorrectionDeltas.money(net),
                w.deltas().earnings().stream()
                        .map(e -> new CorrectionPreview.EarningChange(e.payComponentId(), e.extraPayPart(), e.amount()))
                        .toList(),
                statutory.stream()
                        .map(s -> new CorrectionPreview.StatutoryChange(s.componentId(), s.paidBy().name(),
                                CorrectionDeltas.money(s.base()), CorrectionDeltas.money(s.amount()),
                                CorrectionDeltas.money(s.notDeducted())))
                        .toList(),
                warnings);
        PayrollCredit.CorrectionAmounts amounts = new PayrollCredit.CorrectionAmounts(gross, worker, company, fund,
                topUp, w.target() != null && w.target().lowDay());
        return new Change(original, month, held, amounts, w.deltas().earnings(), statutory, limitedChange,
                totalsLines, held ? null : use.totals(), w.targetFacts(), rows.statutoryVersions(original), cutNotes,
                wallWarning, view);
    }

    /** An arrears line's note: the working, then the ceiling's note when one cut the line. */
    private static String withCutNote(String arrearsNote, String cutNote) {
        if (arrearsNote == null) {
            return cutNote;
        }
        return cutNote == null ? arrearsNote : arrearsNote + "; " + cutNote;
    }

    /**
     * The deductions check (Q13): a correction takes and refunds no deductions, so when the corrected day credit no
     * longer leaves room under the walls ({@code MAX_TOTAL_DEDUCTION_PERCENT}, {@code MIN_WAGE_WALL}, with exactly
     * the formula of {@link CreditDeductions#take}) for what its original took, staff are told to settle it by hand.
     * Only a day credit (DAY, SALARY_DAY) takes deductions.
     *
     * @param target what the corrected day pays for the original's type, or {@code null} when it pays nothing
     * @return the warning, or {@code null} when the deductions still fit
     */
    private String wallWarning(PayrollCredit original, PayResult target, LocalDate date) {
        CreditType type = original.getCreditType();
        BigDecimal applied = original.getTotalDeductionsApplied();
        if ((type != CreditType.DAY && type != CreditType.SALARY_DAY) || applied.signum() <= 0) {
            return null;
        }
        BigDecimal wages = BigDecimal.ZERO;
        BigDecimal floor = BigDecimal.ZERO;
        if (target != null) {
            PayrollCreditService.LineTotals totals = PayrollCreditService.LineTotals.of(target);
            wages = totals.gross().subtract(totals.fund());
            floor = target.minimumWageFloor() == null ? BigDecimal.ZERO : target.minimumWageFloor();
        }
        BigDecimal allowed = deductions.maxAllowedOn(date, wages, floor);
        if (applied.compareTo(allowed) <= 0) {
            return null;
        }
        return "The day's deductions of " + PayText.inr(applied) + " no longer fit the " + deductions.wallTextOn(date)
                + " after this correction (" + PayText.inr(allowed) + " allowed). Refunds aren't automatic yet: settle"
                + " the difference by hand.";
    }

    /**
     * The rate row a correction's statutory line names: the row's rate row in the law the day is priced under (plan §18
     * AT-7). With no late notice that is the original's own line's rate row (the loader checked the two agree); after a
     * notice's arrears it is the notice's, the rate the line's amount is worked out at.
     */
    private static UUID rateIdFor(PayrollCredit original, UUID componentId, CorrectionRows rows) {
        UUID rateId = rows.rateIdOf(original, componentId);
        if (rateId == null) {
            throw new IllegalStateException("No rate row for statutory component " + componentId + " in the law used");
        }
        return rateId;
    }

    /** The preview of the changes: their sums and their fingerprint. */
    private static CorrectionPreview preview(PayrollIngestionRequest corrected, List<CreditCorrection> changes,
                                             List<String> newCreditTypes, List<String> notCorrected) {
        BigDecimal gross = CorrectionDeltas.money(BigDecimal.ZERO);
        BigDecimal net = CorrectionDeltas.money(BigDecimal.ZERO);
        for (CreditCorrection change : changes) {
            gross = gross.add(change.grossChange());
            net = net.add(change.netChange());
        }
        UUID assignmentId = corrected.vacancyApplicationId();
        LocalDate date = corrected.day().date();
        return new CorrectionPreview(assignmentId, date, changes, newCreditTypes, notCorrected, gross, net,
                CorrectionDeltas.fingerprint(assignmentId, date, changes));
    }

    // =================================================================================================================
    // Posting
    // =================================================================================================================

    /**
     * Saves one change: first its running-total changes (a payable change only), so what a decrease could not take off
     * a total goes into the credit's snapshot; then the correction credit, its arrears and statutory lines, and its
     * anomalies. Returns the saved correction credit.
     *
     * @param correctedDay the corrected day of an attendance correction; {@code null} for a late notice's arrears,
     *                     whose snapshot has no day facts ({@link CorrectionSnapshot#forArrears})
     */
    private PayrollCredit post(Change change, UUID headerId, boolean exitReleased,
                               PayrollIngestionRequest.Day correctedDay, Instant at) {
        Map<UUID, BigDecimal> shortfall = new LinkedHashMap<>();
        if (!change.totalsLines().isEmpty()) {
            change.totals().applySigned(change.totalsLines()).forEach((componentId, s) -> {
                if (s.amount().signum() != 0) {
                    shortfall.put(componentId, s.amount());
                }
            });
        }
        CorrectionSnapshot correctionSnapshot = correctedDay == null
                ? CorrectionSnapshot.forArrears(change.original().getId(), change.statutoryVersions(),
                        change.limitedChange(), shortfall)
                : CorrectionSnapshot.of(change.original().getId(), correctedDay, change.targetFacts(),
                        change.statutoryVersions(), change.limitedChange(), shortfall);
        String snapshot = objectMapper.writeValueAsString(correctionSnapshot);
        PayrollCredit credit = credits.save(PayrollCredit.correction(change.original(), headerId, change.month(),
                change.amounts(), snapshot, change.held(), exitReleased, at));
        UUID creditId = credit.getId();
        earnings.saveAll(change.earnings().stream()
                .map(e -> PayrollCreditEarning.arrears(creditId, e.payComponentId(), e.section(), e.insidePayRate(),
                        e.extraPayPart(), e.goesTo(), e.amount()))
                .toList());
        statutoryLines.saveAll(change.statutory().stream()
                .map(s -> s.kind() == StatutoryLineKind.ARREARS
                        ? PayrollCreditStatutory.arrears(creditId, s.componentId(), s.rateId(), s.paidBy(),
                                s.amount(), s.note())
                        : PayrollCreditStatutory.correction(creditId, s.componentId(), s.rateId(), s.paidBy(),
                                s.base(), s.amount(), s.note()))
                .toList());
        raiseAnomalies(credit, change);
        return credit;
    }

    /**
     * The correction's anomalies, on the correction credit like {@code DEDUCTION_CAPPED} on a credit. A correction
     * never raises {@code NEGATIVE_NET}: taking money back is what a negative correction is for. A month whose net it
     * takes below zero is flagged as a whole instead (MONTH_NET_NEGATIVE, {@link MonthNetCheck}, plan §18 AS-62).
     */
    private void raiseAnomalies(PayrollCredit credit, Change change) {
        Instant now = clock.instant();
        if (!change.cutNotes().isEmpty()) {
            anomalies.save(new PayrollAnomaly(credit.getWorkerId(), credit.getCompanyId(), credit.getId(),
                    PayrollAnomalyType.CORRECTION_LIMITED, now, details("A correction's statutory increase was cut by"
                    + " the month's wage ceiling: " + String.join("; ", change.cutNotes()) + ".")));
        }
        if (change.wallWarning() != null) {
            anomalies.save(new PayrollAnomaly(credit.getWorkerId(), credit.getCompanyId(), credit.getId(),
                    PayrollAnomalyType.DEDUCTION_OVER_WALL, now, details(change.wallWarning())));
        }
    }

    /** An anomaly's details, cut to fit {@code payroll_anomaly.details}. */
    private static String details(String text) {
        return PayrollAnomaly.fitText(text);
    }

    // =================================================================================================================
    // Value types
    // =================================================================================================================

    /**
     * A worked-out correction: the preview, the changes behind it (each ready to post), and whether the exit marker
     * covers the day.
     */
    private record Computed(CorrectionPreview preview, List<Change> changes, boolean exitReleased) {
    }

    /**
     * One original whose amounts change: what the corrected day should pay for it, and the change.
     *
     * @param targetInput  the engine input of what the day should pay; {@code null} when it pays nothing for the type,
     *                     and for arrears
     * @param target       its engine run; {@code null} likewise
     * @param targetFacts  the facts the target run used, for the correction's snapshot; {@code null} likewise
     * @param arrearsNotes for a late notice's arrears, each row's working (the line notes); {@code null} for an
     *                     attendance correction
     */
    private record Worked(PayrollCredit original, PayInput targetInput, PayResult target, Deltas deltas,
                          CreditSnapshot.Facts targetFacts, Map<UUID, String> arrearsNotes) {

        boolean held() {
            return original.getStatus() == PayrollCreditStatus.HELD;
        }

        /** Whether these are a late notice's arrears (step 2a-3), not an attendance correction. */
        boolean arrears() {
            return arrearsNotes != null;
        }
    }

    /**
     * One change ready to post.
     *
     * @param totals      the month's running totals as locked (a payable change with capped rows only), else
     *                    {@code null}
     * @param totalsLines what the change adds to (or takes off) those totals
     * @param cutNotes    the notes of the ceiling cuts (each also a warning)
     * @param wallWarning the deductions warning, or {@code null}
     * @param view        the change as the preview shows it
     */
    private record Change(PayrollCredit original, YearMonth month, boolean held,
                          PayrollCredit.CorrectionAmounts amounts, List<EarningDelta> earnings,
                          List<StatutoryLine> statutory, Map<UUID, BigDecimal> limitedChange,
                          List<RunningTotals.Month.Line> totalsLines, RunningTotals.Month totals,
                          CreditSnapshot.Facts targetFacts,
                          List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions, List<String> cutNotes,
                          String wallWarning, CreditCorrection view) {
    }

    /**
     * One correction statutory line.
     *
     * @param kind        CORRECTION for an attendance correction, ARREARS for a late notice's arrears (base 0)
     * @param amount      the change posted (after any ceiling cut)
     * @param notDeducted the part of an increase the ceiling cut this time (0 or more)
     * @param note        why part of it was not deducted, or {@code null}; an arrears line's working first
     */
    private record StatutoryLine(StatutoryLineKind kind, UUID componentId, UUID rateId, PaidBy paidBy, BigDecimal base,
                                 BigDecimal amount, BigDecimal notDeducted, String note) {
    }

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

    /**
     * One target month's use of each capped row while its changes are capped, kept in memory so two changes of the
     * month see each other: what payable credits took (the running total, never below zero, as
     * {@code PayrollRunningTotal.applyCorrection} keeps it) and what the assignment's HELD credits took (netted with
     * their sign).
     */
    private static final class MonthUse {

        private final RunningTotals.Month totals;
        private final Map<UUID, BigDecimal> payable;
        private final Map<UUID, BigDecimal> held;

        private MonthUse(RunningTotals.Month totals, Map<UUID, BigDecimal> payable, Map<UUID, BigDecimal> held) {
            this.totals = totals;
            this.payable = payable;
            this.held = held;
        }

        RunningTotals.Month totals() {
            return totals;
        }

        /**
         * What the row has taken in the month so far: the payable total plus the assignment's HELD lines, netted with
         * their sign, the same sum {@link PayrollCreditService#ingestDay} gives the engine for a new credit (plan §18
         * AP-2). A HELD correction paid in a later month than its original can make the HELD part negative, and it
         * still counts: the HELD credits of a payroll month are released into one month together and netted there, or
         * forfeited together, and a payable credit sits beside them only between the trial's pass and their release.
         * {@link CorrectionDeltas#cap} keeps the headroom at zero or more.
         */
        BigDecimal used(UUID componentId) {
            return payable.getOrDefault(componentId, BigDecimal.ZERO).max(BigDecimal.ZERO)
                    .add(held.getOrDefault(componentId, BigDecimal.ZERO));
        }

        /** Counts a change's line on the row: a HELD change with the held credits, a payable one in the total. */
        void take(UUID componentId, BigDecimal amount, boolean heldChange) {
            if (heldChange) {
                held.merge(componentId, amount, BigDecimal::add);
            } else {
                payable.put(componentId, payable.getOrDefault(componentId, BigDecimal.ZERO).add(amount)
                        .max(BigDecimal.ZERO));
            }
        }
    }
}
