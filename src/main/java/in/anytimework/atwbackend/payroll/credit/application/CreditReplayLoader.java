package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.LockedTerms;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.PreparedLaw;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryEligibilityService;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Reads what re-running the saved credits of ONE day needs (plan §18 AS, step 2a): the vacancy's locked pay terms and
 * the statutory law of the day, checked against what the credits were paid under, and each credit's saved snapshot.
 * The result ({@link ReplayRules}) builds the engine inputs of a credit's original facts (the reproduce guard) and of
 * the corrected facts (what the day should pay), both from exactly the inputs the credit saved.
 *
 * <p><b>Why the checks.</b> A correction is measured against the original's own calculation. When the pay terms or the
 * statutory law of the day are no longer the ones the credit used (a new lock period, a back-dated government notice),
 * re-running it would price the day under other rules, and the difference would be the new rules' arrears, not the
 * corrected facts. Those days are refused until arrears for the rule change exist (step 2a-3).</p>
 *
 * <p>Reads only: it never decides eligibility (that writes) and never reads today's settings, notes or worker facts;
 * they all come from the snapshot. Runs in the caller's transaction.</p>
 */
@Component
class CreditReplayLoader {

    private static final Logger log = LoggerFactory.getLogger(CreditReplayLoader.class);

    private final PayRulesReader payRules;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final ObjectMapper objectMapper;

    CreditReplayLoader(PayRulesReader payRules, PayrollCreditStatutoryRepository statutoryLines,
                       ObjectMapper objectMapper) {
        this.payRules = payRules;
        this.statutoryLines = statutoryLines;
        this.objectMapper = objectMapper;
    }

    /**
     * The rules to re-run {@code originals}, credits of the day {@code corrected} describes.
     *
     * <ol>
     *   <li>The vacancy's locked pay terms on the date must be the ones every original was paid under (the same lock
     *       period and Pay Structure version).</li>
     *   <li>The statutory law on the date must be the one every original was paid under: the same category versions as
     *       its snapshot, and the same rate row for each of its saved statutory lines.</li>
     * </ol>
     *
     * @param corrected the corrected day (its vacancy, designation, type and date)
     * @param originals the day's original credits to re-run (no corrections, none forfeited)
     * @throws BusinessRuleException when the pay terms or the statutory law changed after the day was paid, or a
     *                               credit's snapshot can't be read
     */
    ReplayRules load(PayrollIngestionRequest corrected, List<PayrollCredit> originals) {
        LocalDate date = corrected.day().date();
        LockedTerms terms = payRules.lockedTerms(corrected.vacancyId(), corrected.vacancyType(), date)
                .filter(t -> originals.stream().allMatch(o ->
                        t.vacancyPayStructureId().equals(o.getVacancyPayStructureId())
                                && t.payStructureVersionId().equals(o.getPayStructureVersionId())))
                .orElseThrow(() -> new BusinessRuleException("The vacancy's pay terms for " + PayText.date(date)
                        + " changed after the day was paid, so it can't be corrected."));

        PreparedLaw law = payRules.law(terms.spec(), corrected.designationId(), date);
        Set<UUID> versionsInForce = versionIds(law.versionsUsed());
        Map<UUID, CreditSnapshot> snapshots = new LinkedHashMap<>();
        for (PayrollCredit original : originals) {
            CreditSnapshot snapshot = read(original);
            if (!versionIds(snapshot.statutoryVersions()).equals(versionsInForce)) {
                throw lawChanged(date);
            }
            snapshots.put(original.getId(), snapshot);
        }
        if (!originals.isEmpty()) {
            for (PayrollCreditStatutory line : statutoryLines.findByPayrollCreditIdIn(snapshots.keySet())) {
                if (!line.getStatutoryComponentRateId().equals(
                        law.rateIdByComponentId().get(line.getStatutoryComponentId()))) {
                    throw lawChanged(date);
                }
            }
        }
        return new ReplayRules(terms, law, snapshots);
    }

    /**
     * The refusal for a saved credit that its own saved inputs no longer give back exactly (TR-CC-03): correcting it
     * would post a difference measured against another calculation. The one message for it.
     */
    static BusinessRuleException cannotReproduce(PayrollCredit original) {
        return new BusinessRuleException("The " + PayrollCreditService.label(original.getCreditType()) + " credit of "
                + PayText.date(original.getCreditDate()) + " can't be worked out again exactly from what it saved, so"
                + " it can't be corrected safely. Nothing was changed.");
    }

    private static BusinessRuleException lawChanged(LocalDate date) {
        return new BusinessRuleException("The statutory rules for " + PayText.date(date) + " changed after the day was"
                + " paid (a late government notice), so it can't be corrected until arrears for that notice exist.");
    }

    /** The credit's snapshot, with the parts a re-run needs; a snapshot that lacks them can't be re-run. */
    private CreditSnapshot read(PayrollCredit original) {
        CreditSnapshot snapshot;
        try {
            snapshot = objectMapper.readValue(original.getSettingsSnapshot(), CreditSnapshot.class);
        } catch (JacksonException e) {
            log.error("Credit {} has a snapshot that can't be read, so it can't be corrected", original.getId(), e);
            throw cannotReproduce(original);
        }
        if (snapshot == null || snapshot.settings() == null || snapshot.facts() == null
                || snapshot.statutoryVersions() == null || snapshot.eligibility() == null) {
            log.error("Credit {} has a snapshot without its settings, facts, statutory versions or eligibility, so it"
                    + " can't be corrected", original.getId());
            throw cannotReproduce(original);
        }
        return snapshot;
    }

    private static Set<UUID> versionIds(List<VacancyPayQuote.StatutoryVersionUsed> versions) {
        return versions.stream().map(VacancyPayQuote.StatutoryVersionUsed::versionId).collect(Collectors.toSet());
    }

    /**
     * What re-running the day's saved credits uses: the day's locked pay terms and statutory law (checked to be the
     * originals' own) and each original's snapshot.
     *
     * @param terms     the vacancy's locked pay terms on the date (the company's values)
     * @param law       the statutory law on the date (the engine's structure, the law, and each row's rate id)
     * @param snapshots each original's snapshot, by credit id
     */
    record ReplayRules(LockedTerms terms, PreparedLaw law, Map<UUID, CreditSnapshot> snapshots) {

        ReplayRules {
            Objects.requireNonNull(terms, "terms");
            Objects.requireNonNull(law, "law");
            snapshots = Map.copyOf(snapshots);
        }

        /**
         * The engine input of the original's own facts, VERBATIM from its snapshot: the kind, pay rate, hours, units,
         * days in month, worked shifts, minimum daily wage, age, eligibility, night shift, the month totals at the
         * time, overtime hours and share; with the snapshot's settings and structure notes, the locked company values
         * and the day's law. Run, it must give back the saved credit (the reproduce guard).
         */
        PayInput originalInput(PayrollCredit original) {
            CreditSnapshot snapshot = snapshotOf(original);
            CreditSnapshot.Facts facts = snapshot.facts();
            PayInput.Credit credit = new PayInput.Credit(kindOf(original), facts.payRate(), facts.hours(),
                    facts.units(), facts.daysInMonth(), facts.workedShifts(), facts.minimumDailyWage(),
                    facts.workerAge(), notEligible(snapshot), facts.nightShift(), facts.alreadyThisMonth(),
                    facts.overtimeHours(), facts.share());
            return input(snapshot, credit);
        }

        /**
         * The engine input of what the day should pay for the original's credit type: the original's pinned inputs
         * (pay rate even when the vacancy's rate was raised later, Q4; hours; the month totals at the time; age;
         * minimum wage; eligibility; settings) with only the corrected facts in place, each worked out with exactly
         * the formula a new credit uses ({@link CreditRulesLoader}):
         *
         * <ul>
         *   <li>units: the corrected approved units (Piece Rate);</li>
         *   <li>overtime hours: the corrected approved overtime minutes ÷ 60 (an overtime credit);</li>
         *   <li>worked shifts: 1 when the corrected day was worked inside the shift, else 0 (a Salary day);</li>
         *   <li>share: the corrected day's share of the shift (1 for overtime and a Salary week-off's day).</li>
         * </ul>
         *
         * @throws BusinessRuleException when a Piece Rate day's corrected units aren't approved yet
         */
        PayInput correctedInput(PayrollCredit original, PayrollIngestionRequest corrected) {
            CreditSnapshot snapshot = snapshotOf(original);
            CreditSnapshot.Facts facts = snapshot.facts();
            CreditKind kind = kindOf(original);
            PayrollIngestionRequest.Day day = corrected.day();
            BigDecimal units = corrected.vacancyType() == PayStructureType.PIECE_RATE
                    ? CreditRulesLoader.pieceRateUnits(day) : facts.units();
            BigDecimal overtimeHours = kind == CreditKind.OVERTIME
                    ? CreditRulesLoader.overtimeHours(day.overtimeMinutes()) : null;
            int workedShifts = kind == CreditKind.SALARY_DAY ? CreditRulesLoader.workedShifts(day) : 1;
            BigDecimal share = CreditRulesLoader.shareOf(kind, day.weekOff(), CreditRulesLoader.dayShare(corrected));
            PayInput.Credit credit = new PayInput.Credit(kind, facts.payRate(), facts.hours(), units,
                    facts.daysInMonth(), workedShifts, facts.minimumDailyWage(), facts.workerAge(),
                    notEligible(snapshot), facts.nightShift(), facts.alreadyThisMonth(), overtimeHours, share);
            return input(snapshot, credit);
        }

        /**
         * The facts a target run used, for the correction's snapshot: the run's own credit facts, with the original's
         * pinned extras (whether the date of birth was missing, the trial flags) and the corrected minutes in the
         * shift.
         */
        CreditSnapshot.Facts targetFacts(PayrollCredit original, PayInput target, PayrollIngestionRequest corrected) {
            CreditSnapshot.Facts pinned = snapshotOf(original).facts();
            PayInput.Credit used = target.credit();
            return new CreditSnapshot.Facts(used.payRate(), used.hours(), used.units(), used.daysInMonth(),
                    used.workedShifts(), used.nightShift(), used.minimumDailyWage(), used.workerAge(),
                    pinned.dateOfBirthMissing(), used.overtimeHours(), used.alreadyThisMonth(), pinned.inTrialWindow(),
                    pinned.trialPaid(), pinned.trialPassed(), corrected.day().minutesInShift(), used.share());
        }

        /**
         * The statutory rows with a monthly wage ceiling that applied to the original (today: Employee PF), from the
         * day's law and the original's eligibility: the rows a correction caps and adds to the month's running totals.
         */
        List<UUID> cappedRowIds(PayrollCredit original) {
            return CreditRulesLoader.CreditRules.cappedRowIds(law.law(), notEligible(snapshotOf(original)));
        }

        /**
         * The most a capped row takes in a month, from the day's (pinned) rate row, with the engine's own formula
         * ({@link PayCalculator#monthlyCap}).
         */
        BigDecimal monthlyCap(UUID statutoryComponentId) {
            StatutoryLaw.Row row = row(statutoryComponentId);
            return PayCalculator.monthlyCap(row.wageCeiling(), row.ratePercent());
        }

        /** The statutory row's name in the day's law, e.g. {@code Employee PF}. */
        String rowName(UUID statutoryComponentId) {
            return row(statutoryComponentId).name();
        }

        /** The rate row a statutory component has in the day's law (what a statutory line saves), or {@code null}. */
        UUID rateIdOf(UUID statutoryComponentId) {
            return law.rateIdByComponentId().get(statutoryComponentId);
        }

        /** The statutory category versions the original was paid under (its snapshot's). */
        List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions(PayrollCredit original) {
            return snapshotOf(original).statutoryVersions();
        }

        private PayInput input(CreditSnapshot snapshot, PayInput.Credit credit) {
            return new PayInput(law.forEngine(), credit, terms.companyValues(), law.law(), snapshot.settings(),
                    snapshot.structureNotes());
        }

        private CreditSnapshot snapshotOf(PayrollCredit original) {
            CreditSnapshot snapshot = snapshots.get(original.getId());
            if (snapshot == null) {
                throw new IllegalArgumentException("Credit " + original.getId() + " wasn't loaded for this re-run");
            }
            return snapshot;
        }

        private StatutoryLaw.Row row(UUID statutoryComponentId) {
            return law.law().categories().stream()
                    .flatMap(c -> c.rows().stream())
                    .filter(r -> r.componentId().equals(statutoryComponentId))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Statutory component " + statutoryComponentId
                            + " isn't in the day's law"));
        }

        private static CreditKind kindOf(PayrollCredit original) {
            CreditKind kind = original.getCreditType().engineKind();
            if (kind == null) {
                throw new IllegalArgumentException("Credit " + original.getId() + " is a correction: only an original"
                        + " credit is re-run");
            }
            return kind;
        }

        /** The categories the worker wasn't eligible for when the credit was made (its snapshot's decisions). */
        private static Set<UUID> notEligible(CreditSnapshot snapshot) {
            return snapshot.eligibility().stream()
                    .filter(d -> !d.eligible())
                    .map(StatutoryEligibilityService.Decision::categoryId)
                    .collect(Collectors.toSet());
        }
    }
}
