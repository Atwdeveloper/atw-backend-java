package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionChangeCalculator.Change;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitReleaseRepository;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import jakarta.persistence.EntityManager;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The reads and writes of a day's credit chain that an attendance correction ({@link PayrollCorrectionServiceImpl})
 * and a late notice's arrears ({@link ArrearsDayPoster}) share: the day's chain (read again when posting), the
 * corrections of each original, the exit marker, the parts of earlier corrections' increases a ceiling cut, and the
 * posting of a worked-out change ({@link Change}) as a CORRECTION credit with its lines and anomalies.
 *
 * <p>Split out of {@link PayrollCorrectionServiceImpl} as a pure move (plan {@code docs/payroll-redesign-plan.md} §18
 * BC-10). Not a bean: the service builds it over the beans it already has, so its constructor doesn't change. It keeps
 * no state between calls.</p>
 */
final class CorrectionCreditStore {

    private final PayrollCreditRepository credits;
    private final PayrollCreditEarningRepository earnings;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final PayrollExitReleaseRepository exitReleases;
    private final PayrollAnomalyRepository anomalies;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final Clock clock;

    CorrectionCreditStore(PayrollCreditRepository credits, PayrollCreditEarningRepository earnings,
                          PayrollCreditStatutoryRepository statutoryLines, PayrollExitReleaseRepository exitReleases,
                          PayrollAnomalyRepository anomalies, ObjectMapper objectMapper, EntityManager entityManager,
                          Clock clock) {
        this.credits = credits;
        this.earnings = earnings;
        this.statutoryLines = statutoryLines;
        this.exitReleases = exitReleases;
        this.anomalies = anomalies;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    // =================================================================================================================
    // The day's chain (shared by the preview, the posting and the arrears)
    // =================================================================================================================

    /**
     * The day's chain: its original credits and their corrections, by when they were made. Read again when
     * {@code locking} (posting, under the assignment lock): when the calling transaction already loaded these credits
     * (a preview a moment ago, say), the query hands back those instances as they were then, so a release or forfeit
     * that committed since would be missed and the fingerprint would match the old state.
     */
    List<PayrollCredit> dayChain(UUID assignmentId, LocalDate date, boolean locking) {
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
    static Map<UUID, List<PayrollCredit>> correctionsOf(List<PayrollCredit> chain) {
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
    boolean exitReleased(UUID assignmentId, LocalDate date, boolean locking) {
        return exitReleases.findByVacancyApplicationId(assignmentId).map(marker -> {
            if (locking) {
                entityManager.refresh(marker);
            }
            return marker.coversDay(date);
        }).orElse(false);
    }

    /**
     * Per capped row, the parts of the original's corrections' statutory increases a monthly ceiling cut, summed (read
     * from their snapshots: never deducted, so a later decrease uses them up first). A correction snapshot that can't
     * be read stops the original being corrected again.
     */
    Map<UUID, BigDecimal> limitedOf(PayrollCredit original, List<PayrollCredit> itsCorrections) {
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
    PayrollCredit post(Change change, UUID headerId, boolean exitReleased,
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
    static String details(String text) {
        return PayrollAnomaly.fitText(text);
    }
}
