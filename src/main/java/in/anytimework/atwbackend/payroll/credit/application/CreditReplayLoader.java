package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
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
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Reads what re-running the saved credits of ONE day needs (plan §18 AS, step 2a): the vacancy's locked pay terms, for
 * each credit the statutory law it was paid under and the law the day was last priced under, and each credit's saved
 * snapshot. The result ({@link ReplayRules}) builds the engine inputs of a credit's original facts (the reproduce
 * guard, under the law it was paid under) and of the corrected facts (what the day should pay, under the law it was
 * last priced under), both from exactly the inputs the credit saved.
 *
 * <p><b>Why the checks.</b> A correction is measured against the original's own calculation, so the original is re-run
 * under exactly the law it was paid under: the statutory category versions its snapshot names, whose rate rows its
 * saved lines must name (else it can't be worked out again exactly). The corrected facts are priced under the law the
 * day was last priced under (plan §18 AT-1, AT-7, step 2a-3): the original's versions with each late government notice
 * whose arrears were posted for the day on top, as the day's most recent correction saved them. The posted arrears
 * already brought the day's lines up to that law, so a correction's difference is the corrected facts alone, at the
 * rates the day pays now. Two cases are still refused: pay terms other than the ones the day was paid under (a new lock
 * period or Pay Structure version would price the day under other company values), and versions the day can't be
 * replayed under because a category started or stopped applying to it since it was paid (a designation's statutory
 * switch changed for the date, say).</p>
 *
 * <p>Reads only: it never decides eligibility (that writes) and never reads today's settings, notes or worker facts;
 * they all come from the snapshot. Runs in the caller's transaction.</p>
 */
@Component
class CreditReplayLoader {

    private static final Logger log = LoggerFactory.getLogger(CreditReplayLoader.class);

    /**
     * The order a day's corrections were posted in (plan §18 AT-1): by when, then by id as PostgreSQL orders uuids (by
     * their lower-case text), the order {@code findDayChain} reads them in.
     */
    private static final Comparator<PayrollCredit> POSTING_ORDER = Comparator
            .comparing(PayrollCredit::getCreatedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
            .thenComparing(c -> c.getId().toString());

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
     *   <li>Each original's two laws: the one its snapshot's category versions make (the reproduce guard runs under
     *       it), and the one its last-priced versions make ({@link #lastPricedVersions}; the corrected facts are priced
     *       under it). The law in force on the date is read first and serves every set of versions that is the date's
     *       own, which is every set until a late government notice changes the date's law; any other set is read with
     *       {@link PayRulesReader#lawOfVersions}, each set once per load.</li>
     *   <li>Each original's saved statutory lines must name the rate rows of the law it was paid under.</li>
     * </ol>
     *
     * @param corrected     the corrected day (its vacancy, designation, type and date)
     * @param originals     the day's original credits to re-run (no corrections, none forfeited)
     * @param correctionsOf the day's correction credits that aren't forfeited, by the id of the credit each corrects
     * @throws BusinessRuleException when the pay terms changed after the day was paid, a category started or stopped
     *                               applying to the day since, or a credit's snapshot (or its latest correction's)
     *                               can't be read or doesn't match the credit's saved lines
     */
    ReplayRules load(PayrollIngestionRequest corrected, List<PayrollCredit> originals,
                     Map<UUID, List<PayrollCredit>> correctionsOf) {
        LocalDate date = corrected.day().date();
        LockedTerms terms = payRules.lockedTerms(corrected.vacancyId(), corrected.vacancyType(), date)
                .filter(t -> originals.stream().allMatch(o ->
                        t.vacancyPayStructureId().equals(o.getVacancyPayStructureId())
                                && t.payStructureVersionId().equals(o.getPayStructureVersionId())))
                .orElseThrow(() -> new BusinessRuleException("The vacancy's pay terms for " + PayText.date(date)
                        + " changed after the day was paid, so it can't be corrected."));

        // The laws by their set of category versions, each read once in this load. The date's own law first: with no
        // late notice, every original's versions are its versions.
        PreparedLaw inForce = payRules.law(terms.spec(), corrected.designationId(), date);
        Map<Set<UUID>, PreparedLaw> lawsByVersions = new HashMap<>();
        lawsByVersions.put(versionIds(inForce.versionsUsed()), inForce);
        Map<UUID, PayrollCredit> byId = new LinkedHashMap<>();
        Map<UUID, CreditSnapshot> snapshots = new LinkedHashMap<>();
        Map<UUID, ReplayRules.Laws> laws = new LinkedHashMap<>();
        for (PayrollCredit original : originals) {
            CreditSnapshot snapshot = read(original);
            List<VacancyPayQuote.StatutoryVersionUsed> lastPriced = lastPricedVersions(objectMapper, original,
                    snapshot.statutoryVersions(), correctionsOf.getOrDefault(original.getId(), List.of()));
            PreparedLaw paidUnder = lawOf(snapshot.statutoryVersions(), terms, corrected, lawsByVersions);
            PreparedLaw target = lawOf(lastPriced, terms, corrected, lawsByVersions);
            byId.put(original.getId(), original);
            snapshots.put(original.getId(), snapshot);
            laws.put(original.getId(), new ReplayRules.Laws(paidUnder, target, lastPriced));
        }
        if (!originals.isEmpty()) {
            for (PayrollCreditStatutory line : statutoryLines.findByPayrollCreditIdIn(snapshots.keySet())) {
                if (line.getLineKind() != StatutoryLineKind.CALCULATED) {
                    continue;
                }
                PreparedLaw paidUnder = laws.get(line.getPayrollCreditId()).original();
                if (!line.getStatutoryComponentRateId().equals(
                        paidUnder.rateIdByComponentId().get(line.getStatutoryComponentId()))) {
                    log.error("Credit {} has a statutory line of component {} on rate row {}, which isn't the rate row"
                                    + " of the statutory versions its snapshot names, so it can't be corrected",
                            line.getPayrollCreditId(), line.getStatutoryComponentId(),
                            line.getStatutoryComponentRateId());
                    throw cannotReproduce(byId.get(line.getPayrollCreditId()));
                }
            }
        }
        return new ReplayRules(terms, laws, snapshots);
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

    /**
     * The statutory category versions an original was last priced under (plan §18 AT-1): those its most recent
     * correction credit that isn't forfeited saved (by {@code created_at}, then id), else the original's own. Every
     * correction saves the versions it was priced under, and an arrears correction the late notice's version in place
     * of the one it replaced, so these are the versions the day's lines add up to now. Only that one correction's
     * snapshot is read.
     *
     * @param originalVersions the original's own snapshot versions
     * @param itsCorrections   the original's correction credits (forfeited ones are left out here too)
     * @throws BusinessRuleException ({@link #cannotReproduce}) when that correction's snapshot can't be read or names
     *                               no versions
     */
    static List<VacancyPayQuote.StatutoryVersionUsed> lastPricedVersions(
            ObjectMapper objectMapper, PayrollCredit original,
            List<VacancyPayQuote.StatutoryVersionUsed> originalVersions, List<PayrollCredit> itsCorrections) {
        PayrollCredit latest = itsCorrections.stream()
                .filter(c -> c.getStatus() != PayrollCreditStatus.FORFEITED)
                .max(POSTING_ORDER)
                .orElse(null);
        if (latest == null) {
            return originalVersions;
        }
        CorrectionSnapshot snapshot = readCorrection(objectMapper, latest, original);
        if (snapshot.statutoryVersions() == null) {
            log.error("Correction credit {} has a snapshot without its statutory versions, so credit {} can't be"
                    + " corrected again", latest.getId(), original.getId());
            throw cannotReproduce(original);
        }
        return snapshot.statutoryVersions();
    }

    /**
     * One of an original's correction credits' snapshot ({@link CorrectionSnapshot}): the versions it was priced under
     * and the parts of its increases a ceiling cut. One that can't be read stops the original being corrected again,
     * or given arrears: what is posted for it could no longer be explained.
     *
     * @throws BusinessRuleException ({@link #cannotReproduce}) when the snapshot can't be read or is empty
     */
    static CorrectionSnapshot readCorrection(ObjectMapper objectMapper, PayrollCredit correction,
                                             PayrollCredit original) {
        CorrectionSnapshot snapshot;
        try {
            snapshot = objectMapper.readValue(correction.getSettingsSnapshot(), CorrectionSnapshot.class);
        } catch (JacksonException e) {
            log.error("Correction credit {} has a snapshot that can't be read, so credit {} can't be corrected"
                    + " again", correction.getId(), original.getId(), e);
            throw cannotReproduce(original);
        }
        if (snapshot == null) {
            log.error("Correction credit {} has an empty snapshot, so credit {} can't be corrected again",
                    correction.getId(), original.getId());
            throw cannotReproduce(original);
        }
        return snapshot;
    }

    /**
     * An original credit's snapshot as saved, any part possibly missing ({@code null} for a JSON {@code null}): the
     * caller checks the parts it needs. One that can't be read at all can't be re-run, or given arrears.
     *
     * @throws BusinessRuleException ({@link #cannotReproduce}) when the snapshot can't be read
     */
    static CreditSnapshot readSnapshot(ObjectMapper objectMapper, PayrollCredit original) {
        try {
            return objectMapper.readValue(original.getSettingsSnapshot(), CreditSnapshot.class);
        } catch (JacksonException e) {
            log.error("Credit {} has a snapshot that can't be read, so it can't be corrected", original.getId(), e);
            throw cannotReproduce(original);
        }
    }

    /**
     * The refusal for versions the day can't be replayed under: a category applies to the day under them now that
     * didn't when it was paid, or the reverse (plan §18 AT-7).
     */
    private static BusinessRuleException lawChanged(LocalDate date) {
        return new BusinessRuleException("The statutory rules for " + PayText.date(date) + " changed after the day was"
                + " paid in a way a correction can't follow (a category started or stopped applying), so it can't be"
                + " corrected.");
    }

    /**
     * The law the given category versions make on the corrected day: from the laws already read in this load when one
     * has exactly these versions, else read once ({@link PayRulesReader#lawOfVersions}) and kept for the next original.
     */
    private PreparedLaw lawOf(List<VacancyPayQuote.StatutoryVersionUsed> versions, LockedTerms terms,
                              PayrollIngestionRequest corrected, Map<Set<UUID>, PreparedLaw> lawsByVersions) {
        Set<UUID> ids = versionIds(versions);
        PreparedLaw known = lawsByVersions.get(ids);
        if (known != null) {
            return known;
        }
        LocalDate date = corrected.day().date();
        PreparedLaw law = payRules.lawOfVersions(terms.spec(), corrected.designationId(), date, ids)
                .orElseThrow(() -> lawChanged(date));
        lawsByVersions.put(ids, law);
        return law;
    }

    /** The credit's snapshot, with the parts a re-run needs; a snapshot that lacks them can't be re-run. */
    private CreditSnapshot read(PayrollCredit original) {
        CreditSnapshot snapshot = readSnapshot(objectMapper, original);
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
     * What re-running the day's saved credits uses: the day's locked pay terms (checked to be the originals' own), and
     * per original its two laws and its snapshot. It is also the {@link CorrectionRows} of an attendance correction:
     * the rows, ceilings and rate rows of the law each original's day is priced under now.
     *
     * @param terms     the vacancy's locked pay terms on the date (the company's values)
     * @param laws      each original's laws, by credit id
     * @param snapshots each original's snapshot, by credit id
     */
    record ReplayRules(LockedTerms terms, Map<UUID, Laws> laws, Map<UUID, CreditSnapshot> snapshots)
            implements CorrectionRows {

        ReplayRules {
            Objects.requireNonNull(terms, "terms");
            laws = Map.copyOf(laws);
            snapshots = Map.copyOf(snapshots);
        }

        /**
         * One original's two laws (plan §18 AT-7). Both are the date's own law until a late government notice changes
         * it; then {@code original} stays the law the credit was paid under, and {@code target} follows the arrears
         * posted for the day.
         *
         * @param original       the law the credit was paid under (its snapshot's versions): the reproduce guard runs
         *                       under it
         * @param target         the law the day was last priced under: the corrected facts are priced under it, and a
         *                       correction line names its rate rows
         * @param targetVersions the versions that make {@code target}, as the day's most recent correction (or else the
         *                       original) saved them: the correction saves them again
         */
        record Laws(PreparedLaw original, PreparedLaw target,
                    List<VacancyPayQuote.StatutoryVersionUsed> targetVersions) {

            Laws {
                Objects.requireNonNull(original, "original");
                Objects.requireNonNull(target, "target");
                targetVersions = List.copyOf(targetVersions);
            }
        }

        /**
         * The engine input of the original's own facts, VERBATIM from its snapshot: the kind, pay rate, hours, units,
         * days in month, worked shifts, minimum daily wage, age, eligibility, night shift, the month totals at the
         * time, overtime hours and share; with the snapshot's settings and structure notes, the locked company values
         * and the law the credit was paid under. Run, it must give back the saved credit (the reproduce guard).
         */
        PayInput originalInput(PayrollCredit original) {
            CreditSnapshot snapshot = snapshotOf(original);
            CreditSnapshot.Facts facts = snapshot.facts();
            PayInput.Credit credit = new PayInput.Credit(kindOf(original), facts.payRate(), facts.hours(),
                    facts.units(), facts.daysInMonth(), facts.workedShifts(), facts.minimumDailyWage(),
                    facts.workerAge(), notEligible(snapshot), facts.nightShift(), facts.alreadyThisMonth(),
                    facts.overtimeHours(), facts.share());
            return input(original, snapshot, credit, lawsOf(original).original());
        }

        /**
         * The engine input of what the day should pay for the original's credit type, under the law the day was last
         * priced under: the original's pinned inputs (pay rate even when the vacancy's rate was raised later, Q4;
         * hours; the month totals at the time; age; minimum wage; eligibility; settings) with only the corrected facts
         * in place, each worked out with exactly the formula a new credit uses ({@link CreditRulesLoader}):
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
            BigDecimal share = CreditRulesLoader.shareOf(kind, day.dayOff(), CreditRulesLoader.dayShare(corrected));
            PayInput.Credit credit = new PayInput.Credit(kind, facts.payRate(), facts.hours(), units,
                    facts.daysInMonth(), workedShifts, facts.minimumDailyWage(), facts.workerAge(),
                    notEligible(snapshot), facts.nightShift(), facts.alreadyThisMonth(), overtimeHours, share);
            return input(original, snapshot, credit, lawsOf(original).target());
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
         * The statutory rows with a monthly wage ceiling that apply to the original (today: Employee PF), from the law
         * the day is priced under and the original's eligibility: the rows a correction caps and adds to the month's
         * running totals.
         */
        @Override
        public List<UUID> cappedRowIds(PayrollCredit original) {
            return CreditRulesLoader.CreditRules.cappedRowIds(lawsOf(original).target().law(),
                    notEligible(snapshotOf(original)));
        }

        /**
         * The most a capped row takes in a month, from the rate row of the law the day is priced under, with the
         * engine's own formula ({@link PayCalculator#monthlyCap}).
         */
        @Override
        public BigDecimal monthlyCap(PayrollCredit original, UUID statutoryComponentId) {
            StatutoryLaw.Row row = row(lawsOf(original).target(), statutoryComponentId);
            return PayCalculator.monthlyCap(row.wageCeiling(), row.ratePercent());
        }

        /** The statutory row's name in the law the day is priced under, e.g. {@code Employee PF}. */
        @Override
        public String rowName(PayrollCredit original, UUID statutoryComponentId) {
            return row(lawsOf(original).target(), statutoryComponentId).name();
        }

        /**
         * The rate row a statutory component has in the law the day is priced under (what a correction line saves), or
         * {@code null}. With no late notice it is the original's own line's rate row (the loader checked they agree).
         */
        @Override
        public UUID rateIdOf(PayrollCredit original, UUID statutoryComponentId) {
            return lawsOf(original).target().rateIdByComponentId().get(statutoryComponentId);
        }

        /**
         * The rate row a statutory component has in the law the original was paid under, or {@code null}: what the
         * reproduce guard expects its saved lines to name.
         */
        UUID originalRateIdOf(PayrollCredit original, UUID statutoryComponentId) {
            return lawsOf(original).original().rateIdByComponentId().get(statutoryComponentId);
        }

        /**
         * The statutory category versions the correction is priced under: the versions the day was last priced under
         * (the original's own until a late notice's arrears were posted), which the correction's snapshot saves.
         */
        @Override
        public List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions(PayrollCredit original) {
            return lawsOf(original).targetVersions();
        }

        /** The law the original was paid under (its snapshot's versions). */
        PreparedLaw originalLaw(PayrollCredit original) {
            return lawsOf(original).original();
        }

        /** The law the original's day was last priced under. */
        PreparedLaw targetLaw(PayrollCredit original) {
            return lawsOf(original).target();
        }

        private PayInput input(PayrollCredit original, CreditSnapshot snapshot, PayInput.Credit credit,
                               PreparedLaw law) {
            return new PayInput(law.forEngine(), credit, companyValues(original, snapshot), law.law(),
                    snapshot.settings(), snapshot.structureNotes());
        }

        /**
         * The company values a re-run uses: the pay terms' own, and for a Festival Work credit the festival's multiplier
         * it pinned on the Festival Pay component (step 2f, plan §18 AY-3), so a correction pays the festival exactly
         * as the day did.
         */
        private Map<UUID, BigDecimal> companyValues(PayrollCredit original, CreditSnapshot snapshot) {
            if (original.getCreditType() != CreditType.FESTIVAL_WORK) {
                return terms.companyValues();
            }
            CreditSnapshot.Festival festival = snapshot.festival();
            if (festival == null || festival.multiplier() == null) {
                log.error("Festival work credit {} has a snapshot without its festival, so it can't be corrected",
                        original.getId());
                throw cannotReproduce(original);
            }
            if (festival.componentId() == null) {
                return terms.companyValues();
            }
            Map<UUID, BigDecimal> values = new HashMap<>(terms.companyValues());
            values.put(festival.componentId(), festival.multiplier());
            return Map.copyOf(values);
        }

        private CreditSnapshot snapshotOf(PayrollCredit original) {
            CreditSnapshot snapshot = snapshots.get(original.getId());
            if (snapshot == null) {
                throw new IllegalArgumentException("Credit " + original.getId() + " wasn't loaded for this re-run");
            }
            return snapshot;
        }

        private Laws lawsOf(PayrollCredit original) {
            Laws found = laws.get(original.getId());
            if (found == null) {
                throw new IllegalArgumentException("Credit " + original.getId() + " wasn't loaded for this re-run");
            }
            return found;
        }

        private static StatutoryLaw.Row row(PreparedLaw law, UUID statutoryComponentId) {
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
