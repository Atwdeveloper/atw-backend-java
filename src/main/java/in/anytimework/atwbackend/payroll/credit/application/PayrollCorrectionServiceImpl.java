package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.CreditCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrectionCredit;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionChangeCalculator.Change;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionChangeCalculator.Worked;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Deltas;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Posted;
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
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.ReadCommittedGuard;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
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
 * as a correction does (the same methods, over the notice's rows: {@link CorrectionRows}), so the two never differ on
 * the month, ceiling or money-state rules.</p>
 *
 * <p><b>Its parts</b> (split out as a pure move, plan §18 BC-10; not beans: the constructor builds them over the beans
 * it already has): {@link CorrectionCreditStore} reads the day's chain and posts a worked-out change,
 * {@link CorrectionChangeCalculator} works out each change in the month it is paid in (steps 4 to 6), and
 * {@link ArrearsDayPoster} works out and posts one day's late-notice arrears.</p>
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

    private final PayrollCreditRepository credits;
    private final PayrollCreditEarningRepository earnings;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final PayrollCorrectionRepository corrections;
    private final MonthNetCheck monthNetCheck;
    private final CreditReplayLoader replayLoader;
    private final Clock clock;
    private final ReleasedPayWatch releasedPay;
    private final CorrectionCreditStore creditStore;
    private final CorrectionChangeCalculator changeCalculator;
    private final ArrearsDayPoster arrearsDayPoster;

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
        this.monthNetCheck = monthNetCheck;
        this.replayLoader = replayLoader;
        this.clock = clock;
        this.releasedPay = releasedPay;
        // Not beans (plan §18 BC-10): built here over the beans this service already has, so its constructor, and
        // every test that builds it, stay as they were.
        this.creditStore = new CorrectionCreditStore(credits, earnings, statutoryLines, exitReleases, anomalies,
                objectMapper, entityManager, clock);
        this.changeCalculator = new CorrectionChangeCalculator(payrollMonths, runningTotals, statutoryLines,
                deductions);
        this.arrearsDayPoster = new ArrearsDayPoster(credits, corrections, statutoryLines, anomalies, monthNetCheck,
                objectMapper, clock, versionReader, creditStore, changeCalculator);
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
            posted.add(creditStore.post(change, saved.getId(), computed.exitReleased(), corrected.day(), at));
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
     * other and one failing day undoes only itself (AT-15). The steps are on {@link ArrearsDayPoster#postArrearsDay},
     * which does the work inside this transaction.
     *
     * @throws IllegalStateException inside a REPEATABLE READ or SERIALIZABLE transaction
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ArrearsDayResult postArrearsDay(ArrearsDayRequest request) {
        return arrearsDayPoster.postArrearsDay(request);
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
        List<PayrollCredit> chain = creditStore.dayChain(assignmentId, date, locking);
        List<PayrollCredit> originals = chain.stream()
                .filter(c -> !c.isCorrection())
                .sorted(CorrectionChangeCalculator.PROCESSING_ORDER)
                .toList();
        if (originals.isEmpty()) {
            throw new BusinessRuleException(PayText.date(date) + " has no credit for this assignment, so there is"
                    + " nothing to correct: enter the day normally.");
        }
        originals.forEach(original -> requireSameDay(original, corrected));
        Map<UUID, List<PayrollCredit>> correctionsOf = CorrectionCreditStore.correctionsOf(chain);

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
                && creditStore.exitReleased(assignmentId, date, locking);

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
        List<Change> changes = changeCalculator.changes(corrected.companyId(), corrected.workerId(), assignmentId,
                worked, rules, exitReleased, locking);
        List<CreditCorrection> views = changes.stream().map(Change::view).toList();
        return new Computed(preview(corrected, views, newCreditTypes, notCorrected), changes, exitReleased);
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
     * parts of their statutory increases a ceiling cut ({@link CorrectionCreditStore#limitedOf}).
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
        return new Posted(postedEarnings, postedStatutory, topUp, creditStore.limitedOf(original, itsCorrections));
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
    // Value types
    // =================================================================================================================

    /**
     * A worked-out correction: the preview, the changes behind it (each ready to post), and whether the exit marker
     * covers the day.
     */
    private record Computed(CorrectionPreview preview, List<Change> changes, boolean exitReleased) {
    }
}
