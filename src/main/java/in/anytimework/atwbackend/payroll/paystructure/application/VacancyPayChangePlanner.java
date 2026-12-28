package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValue;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValueRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository.PeriodHead;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Works out what a pay terms change of running vacancies would do (payroll redesign step 2e, plan §18 AW-1, AW-2):
 * which vacancies change and which are skipped, and why; the company values each changed vacancy is left with; the new
 * terms' quote on the change date and the checks that refuse them; and, for a preview, the money per day. The preview
 * shows the plan; the save works it out again and hands it to {@link VacancyPayChangeWriter}, so a saved change has
 * passed every check at the moment it was saved, whatever the preview said earlier.
 *
 * <p><b>One vacancy at a time, read in batches.</b> The candidates' latest periods, their versions, their period values
 * and their facts are read once for all of them (IN lists of at most {@value #IN_LIST_CHUNK} ids); a Pay Structure
 * version is loaded once per plan. The vacancies are then planned one by one, by vacancy code, so a TYPE move lists
 * them in a stable order. Each vacancy that can't change is a skip with its reason: one vacancy never stops a TYPE move
 * of the others. Only an unexpected error stops the whole plan.</p>
 *
 * <p><b>The checks (plan §18 AW-2).</b> The new terms are quoted on the change date with the engine
 * ({@link VacancyPayTermsServiceImpl#quoteChange}); the quote's blocks refuse them (legal limits, overtime allowed with
 * no Overtime Pay, overtime out of reach). A minimum-wage failure refuses them only when the change causes it: when the
 * vacancy's current terms, quoted on the same day ({@link VacancyPayTermsServiceImpl#quoteLockedAt}), also fail it,
 * it is a warning instead, because the automatic top-up already pays the gap. The gross pay cap works as at publish.
 * A value that lowers pay only adds a warning: nothing is enforced for it.</p>
 *
 * <p><b>Only the latest period's values count.</b> The vacancy's draft picks ({@code vacancy_pay_value}, the
 * {@code payValues} of its facts) are never used: they are what the vacancy form last held, while the latest period
 * holds the values in force, so they are dropped from the facts before anything is quoted.</p>
 *
 * <p><b>Reads only</b>, in the caller's transaction (no {@code @Transactional} of its own): the previews' read-only
 * one, or the save's, which then writes the plan. A refused quote of one vacancy is caught here and becomes a skip;
 * both quote methods leave the caller's transaction usable when they refuse ({@code noRollbackFor}).</p>
 */
@Component
class VacancyPayChangePlanner {

    /** The most vacancy rows a preview or a save result lists; the counts always cover every vacancy. */
    static final int MAX_LISTED = 200;

    /** The most changing vacancies a preview's money quotes (each one's current terms are quoted too). */
    static final int MAX_QUOTED = 200;

    /** The most ids in one IN list. */
    static final int IN_LIST_CHUNK = 1000;

    /** A listed vacancy's company name when the company can't be found. */
    static final String COMPANY_NOT_FOUND = "(company not found)";

    /** The skip text of a TYPE move's vacancy whose latest period changed between its planning and the write. */
    static final String CHANGED_WHILE_SAVING_TEXT = "Its pay terms changed while saving.";

    /** The skip text of a running vacancy with no pay terms period (published before pay terms were locked). */
    static final String NO_PAY_TERMS_TEXT = "It has no locked pay terms.";

    /** The skip text of a vacancy whose facts can no longer be read (it was removed while the plan was read). */
    static final String NOT_RUNNING_TEXT = "It isn't running any more.";

    /** The skip text of a vacancy whose pay terms are on another Pay Structure than the version moved to. */
    static final String OTHER_STRUCTURE_TEXT = "Its pay terms use another Pay Structure.";

    /** The money's only note when no vacancy changes. */
    static final String NO_MONEY = "No vacancy would change, so there is no money to work out.";

    /** The token of {@code GROSS_PAY_CAP_ENFORCEMENT} that refuses a vacancy over its designation's cap. */
    private static final String BLOCK = "BLOCK";

    private static final Logger log = LoggerFactory.getLogger(VacancyPayChangePlanner.class);
    private static final Comparator<RunningVacancy> BY_CODE = Comparator.comparing(RunningVacancy::vacancyCode,
            Comparator.nullsLast(Comparator.<String>naturalOrder()));

    private final VacancyPayTermsServiceImpl payTerms;
    private final PayStructureLoader loader;
    private final PayStructureRepository structures;
    private final PayStructureVersionRepository versions;
    private final VacancyPayStructureRepository periods;
    private final VacancyPayComponentValueRepository periodValues;
    private final RunningVacancyLookup runningVacancies;
    private final DesignationLookupService designations;
    private final PayrollSettingReader settings;
    private final CompanyLookupService companies;

    VacancyPayChangePlanner(VacancyPayTermsServiceImpl payTerms, PayStructureLoader loader,
                            PayStructureRepository structures, PayStructureVersionRepository versions,
                            VacancyPayStructureRepository periods, VacancyPayComponentValueRepository periodValues,
                            RunningVacancyLookup runningVacancies, DesignationLookupService designations,
                            PayrollSettingReader settings, CompanyLookupService companies) {
        this.payTerms = payTerms;
        this.loader = loader;
        this.structures = structures;
        this.versions = versions;
        this.periods = periods;
        this.periodValues = periodValues;
        this.runningVacancies = runningVacancies;
        this.designations = designations;
        this.settings = settings;
        this.companies = companies;
    }

    // =================================================================================================================
    // The plan
    // =================================================================================================================

    /**
     * The version a move puts the vacancies on.
     *
     * @param structureId the version's Pay Structure: a vacancy moves only within its own
     * @param type        that Pay Structure's vacancy type
     */
    record Target(UUID versionId, int versionNo, LocalDate versionEffectiveFrom, UUID structureId,
                  PayStructureType type) {

        PayChangePreviewView.Target view() {
            return new PayChangePreviewView.Target(versionId, type, versionNo, versionEffectiveFrom);
        }
    }

    /**
     * One vacancy of a plan.
     *
     * @param vacancy       the running vacancy, with the workers assigned to it today
     * @param basisPeriodId its latest period when planned: the period the change follows. The writer checks, under the
     *                      lock, that it is still the latest. {@code null} when it has none
     * @param fromVersionId the version of that period; {@code null} when it has none
     * @param toVersionId   the version of the new terms (the version moved to, or for a lock break its own version);
     *                      {@code null} when unknown
     * @param skipReason    why it is skipped; {@code null} for {@code CHANGE}
     * @param skipText      the skip reason in a plain sentence; {@code null} for {@code CHANGE}
     * @param picks         the company values the new terms were quoted with
     * @param after         the new terms' quote on the change date: saved with the new period; {@code null} when it
     *                      was not quoted (or the quote was refused)
     * @param valueChanges  the company values that change
     * @param blocks        what refuses the new terms; empty unless the skip reason is {@code BLOCKED}
     * @param warnings      the quote's warnings, the minimum-wage and gross pay cap warnings, and the lowered pay
     */
    record Row(RunningVacancy vacancy, UUID basisPeriodId, UUID fromVersionId, Integer fromVersionNo,
               UUID toVersionId, Integer toVersionNo, PayChangeVacancyRow.Outcome outcome,
               PayChangeSkipReason skipReason, String skipText, List<VacancyPayValue> picks, VacancyPayQuote after,
               List<PayValueChange> valueChanges, List<String> blocks, List<String> warnings) {

        Row {
            Objects.requireNonNull(vacancy, "vacancy");
            Objects.requireNonNull(outcome, "outcome");
            picks = picks == null ? List.of() : List.copyOf(picks);
            valueChanges = valueChanges == null ? List.of() : List.copyOf(valueChanges);
            blocks = blocks == null ? List.of() : List.copyOf(blocks);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        /** Whether the vacancy gets a new period. */
        boolean changes() {
            return outcome == PayChangeVacancyRow.Outcome.CHANGE;
        }

        /**
         * This vacancy skipped because its latest period changed after it was planned (a TYPE move's re-check under
         * the lock). Its value changes and warnings were worked out on the old latest period, so they are dropped.
         */
        Row skippedWhileSaving() {
            return new Row(vacancy, basisPeriodId, fromVersionId, fromVersionNo, toVersionId, toVersionNo,
                    PayChangeVacancyRow.Outcome.SKIP, PayChangeSkipReason.CHANGED_WHILE_SAVING,
                    CHANGED_WHILE_SAVING_TEXT, List.of(), null, List.of(), List.of(), List.of());
        }

        PayChangeVacancyRow view(String companyName) {
            return new PayChangeVacancyRow(vacancy.vacancyId(), vacancy.vacancyCode(), vacancy.companyId(),
                    companyName, vacancy.activeWorkerIds().size(), fromVersionNo, toVersionNo, outcome, skipReason,
                    skipText, valueChanges, blocks, warnings);
        }
    }

    /**
     * A planned pay terms change.
     *
     * @param effectiveFrom the change's first day
     * @param vacancyType   the pay type of its vacancies
     * @param vacancyId     the vacancy, for scope {@code VACANCY}; {@code null} for scope {@code TYPE}
     * @param target        the version a move puts the vacancies on; {@code null} for a lock break
     * @param rows          every candidate vacancy, by vacancy code
     * @param money         the money per day (previews only); {@code null} on the save
     */
    record Plan(VacancyPayChangeKind kind, VacancyPayChangeScope scope, LocalDate effectiveFrom,
                PayStructureType vacancyType, UUID vacancyId, Target target, List<Row> rows, PayChangeMoney money) {

        Plan {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(effectiveFrom, "effectiveFrom");
            Objects.requireNonNull(vacancyType, "vacancyType");
            rows = List.copyOf(rows);
        }

        /** The vacancies that get a new period, by vacancy code. */
        List<Row> changing() {
            return rows.stream().filter(Row::changes).toList();
        }

        int skipped() {
            return (int) rows.stream().filter(r -> !r.changes()).count();
        }

        /** The workers to tell: every worker assigned today to a changing vacancy, each once. */
        Set<UUID> workers() {
            Set<UUID> ids = new HashSet<>();
            changing().forEach(r -> ids.addAll(r.vacancy().activeWorkerIds()));
            return ids;
        }

        /** The companies of the changing vacancies, each once: their owners are emailed. */
        Set<UUID> companies() {
            return changing().stream().map(r -> r.vacancy().companyId()).filter(Objects::nonNull)
                    .collect(Collectors.toSet());
        }

        /** The skipped vacancies counted by reason, in the order of {@link PayChangeSkipReason}. */
        List<SkipCount> skipCounts() {
            Map<PayChangeSkipReason, Integer> counts = new EnumMap<>(PayChangeSkipReason.class);
            rows.stream().filter(r -> !r.changes()).forEach(r -> counts.merge(r.skipReason(), 1, Integer::sum));
            return counts.entrySet().stream().map(e -> new SkipCount(e.getKey(), e.getValue())).toList();
        }

        /** The same plan with other rows (the writer's re-check). */
        Plan withRows(List<Row> newRows) {
            return new Plan(kind, scope, effectiveFrom, vacancyType, vacancyId, target, newRows, money);
        }
    }

    /** The rows a preview or a save result lists, and whether rows were left out. */
    record Listing(List<PayChangeVacancyRow> rows, boolean cut) {

        Listing {
            rows = List.copyOf(rows);
        }
    }

    // =================================================================================================================
    // Planning
    // =================================================================================================================

    /**
     * Plans a move (owner decision AW-1: "keep real choices"): for each candidate, its latest period's values carried
     * to the target version ({@link VacancyPayValueCarry#move}), the new terms quoted on the date and checked.
     *
     * @param today     today (IST); the date must come after it
     * @param withMoney whether to work out the money per day (previews)
     * @throws BusinessRuleException     (422) when the date is not after today, the version is a draft or starts after
     *                                   the date, or the one vacancy isn't running on the date
     * @throws ResourceNotFoundException (404) when the version doesn't exist, or the one vacancy has no pay terms
     */
    Plan planMove(MovePayTermsCommand command, LocalDate today, boolean withMoney) {
        Objects.requireNonNull(command, "command");
        LocalDate date = command.effectiveFrom();
        requireFromTomorrow(date, today);
        Target target = target(command.payStructureVersionId(), date);
        boolean one = command.scope() == VacancyPayChangeScope.VACANCY;
        List<RunningVacancy> candidates = one ? oneRunning(command.vacancyId(), date)
                : runningVacancies.findPublishedRunningOnOrAfter(date).stream()
                        .filter(v -> v.vacancyType() == target.type())
                        .sorted(BY_CODE)
                        .toList();
        Basis basis = basis(candidates);
        Lookups lookups = new Lookups(date, candidates);
        List<Row> rows = new ArrayList<>(candidates.size());
        for (RunningVacancy vacancy : candidates) {
            rows.add(moveRow(vacancy, target, basis, lookups));
        }
        return new Plan(VacancyPayChangeKind.MOVE, command.scope(), date, target.type(),
                one ? command.vacancyId() : null, target, rows, withMoney ? money(rows, basis, lookups) : null);
    }

    /**
     * Plans a lock break: the requested values set on the vacancy's latest period's values
     * ({@link VacancyPayValueCarry#breakLock}), on the same version, quoted on the date and checked. Unlike a move,
     * a refused value or a refused quote is not a skip but the answer (422): the break is for this one vacancy.
     *
     * @param today     today (IST); the date must come after it
     * @param withMoney whether to work out the money per day (previews)
     * @throws BusinessRuleException     (422) when the date is not after today, the vacancy isn't running on the date,
     *                                   a requested value is refused or the new terms can't be quoted
     * @throws ResourceNotFoundException (404) when the vacancy has no pay terms
     */
    Plan planBreak(BreakLockCommand command, LocalDate today, boolean withMoney) {
        Objects.requireNonNull(command, "command");
        LocalDate date = command.effectiveFrom();
        requireFromTomorrow(date, today);
        List<RunningVacancy> candidates = oneRunning(command.vacancyId(), date);
        RunningVacancy vacancy = candidates.get(0);
        Basis basis = basis(candidates);
        Lookups lookups = new Lookups(date, candidates);
        List<VacancyPayValueCarry.Requested> requested = command.values().stream()
                .map(v -> v == null ? new VacancyPayValueCarry.Requested(null, null, null)
                        : new VacancyPayValueCarry.Requested(v.componentId(), v.value(), v.startsAfterHours()))
                .toList();
        List<Row> rows = List.of(breakRow(vacancy, requested, basis, lookups));
        return new Plan(VacancyPayChangeKind.LOCK_BREAK, VacancyPayChangeScope.VACANCY, date, vacancy.vacancyType(),
                vacancy.vacancyId(), null, rows, withMoney ? money(rows, basis, lookups) : null);
    }

    /**
     * The rows to list: the changing vacancies first, then the skipped ones, each by vacancy code, at most
     * {@value #MAX_LISTED}, with their company names (one batch read for the listed rows only).
     */
    Listing listing(List<Row> rows) {
        List<Row> ordered = new ArrayList<>(rows);
        ordered.sort(Comparator.comparing((Row r) -> r.changes() ? 0 : 1).thenComparing(Row::vacancy, BY_CODE));
        List<Row> listed = ordered.subList(0, Math.min(ordered.size(), MAX_LISTED));
        Set<UUID> companyIds = listed.stream().map(r -> r.vacancy().companyId()).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, CompanySummary> names = companyIds.isEmpty() ? Map.of() : companies.getExisting(companyIds);
        List<PayChangeVacancyRow> views = listed.stream()
                .map(r -> r.view(companyName(names, r.vacancy().companyId())))
                .toList();
        return new Listing(views, ordered.size() > listed.size());
    }

    /**
     * The latest period of each vacancy (the one starting last), by vacancy; a vacancy with none is left out. One
     * projection read per {@value #IN_LIST_CHUNK} vacancies. The plan's basis, the writer's re-check under the lock
     * and the cancel's later-change check all read it here.
     */
    Map<UUID, PeriodHead> latestPeriods(Collection<UUID> vacancyIds) {
        Map<UUID, PeriodHead> latest = new HashMap<>();
        for (List<UUID> chunk : chunks(vacancyIds)) {
            for (PeriodHead head : periods.findPeriodHeadsByVacancyIdIn(chunk)) {
                latest.merge(head.getVacancyId(), head,
                        (kept, next) -> next.getEffectiveFrom().isAfter(kept.getEffectiveFrom()) ? next : kept);
            }
        }
        return latest;
    }

    /**
     * Refuses a date that is not after today (build choice D12 "follow the date": a pay terms change starts tomorrow
     * or later, any day of the month, for every type and both tools), as 422 on {@code effectiveFrom}.
     */
    static void requireFromTomorrow(LocalDate date, LocalDate today) {
        Objects.requireNonNull(date, "date");
        if (!date.isAfter(today)) {
            throw refusal("effectiveFrom", fromTomorrowText(today));
        }
    }

    /** The text of {@link #requireFromTomorrow}'s refusal. */
    static String fromTomorrowText(LocalDate today) {
        return "Pick a date from tomorrow (" + PayText.date(today.plusDays(1)) + ") or later: a pay terms change never"
                + " starts today or earlier.";
    }

    // =================================================================================================================
    // Target and candidates
    // =================================================================================================================

    /**
     * The version a move puts the vacancies on: it must be ACTIVE and start on or before the change's date (its own
     * {@code effectiveFrom} is when it may first be used).
     */
    private Target target(UUID versionId, LocalDate date) {
        Objects.requireNonNull(versionId, "versionId");
        PayStructureVersion version = versions.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("No Pay Structure version " + versionId + "."));
        PayStructure structure = structures.findById(version.getPayStructureId())
                .orElseThrow(() -> new IllegalStateException("The Pay Structure " + version.getPayStructureId()
                        + " of version " + versionId + " is missing"));
        PayStructureType type = structure.getVacancyType();
        if (!version.isActive()) {
            throw refusal("payStructureVersionId",
                    type.label() + " version " + version.getVersionNo() + " is a draft: activate it first.");
        }
        if (version.getEffectiveFrom().isAfter(date)) {
            throw refusal("effectiveFrom", type.label() + " version " + version.getVersionNo() + " starts on "
                    + PayText.date(version.getEffectiveFrom()) + ": pick that date or later.");
        }
        return new Target(version.getId(), version.getVersionNo(), version.getEffectiveFrom(),
                version.getPayStructureId(), type);
    }

    /**
     * The one vacancy of a VACANCY move or a lock break, running on the date: PUBLISHED and ending on or after it.
     * 404 when it has no pay terms at all (it was never published, or doesn't exist), else 422 when it doesn't run
     * then.
     */
    private List<RunningVacancy> oneRunning(UUID vacancyId, LocalDate date) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        List<RunningVacancy> found = runningVacancies.findRunning(List.of(vacancyId), date);
        if (!found.isEmpty()) {
            return found;
        }
        if (!periods.existsByVacancyId(vacancyId)) {
            throw new ResourceNotFoundException(VacancyPayTermsServiceImpl.NO_PAY_TERMS);
        }
        throw new BusinessRuleException("This vacancy isn't running on " + PayText.date(date) + ": it ends before"
                + " then, or it is no longer published.");
    }

    /** What the plan reads once for all its candidates. */
    private record Basis(Map<UUID, PeriodHead> latest, Map<UUID, PayStructureVersion> versions,
                         Map<UUID, List<VacancyPayComponentValue>> values, Map<UUID, VacancyPayFacts> facts) {
    }

    /**
     * Reads, for every candidate at once: its latest period, that period's version and values, and its facts (without
     * the draft picks).
     */
    private Basis basis(List<RunningVacancy> candidates) {
        if (candidates.isEmpty()) {
            return new Basis(Map.of(), Map.of(), Map.of(), Map.of());
        }
        List<UUID> vacancyIds = candidates.stream().map(RunningVacancy::vacancyId).toList();
        Map<UUID, PeriodHead> latest = latestPeriods(vacancyIds);
        Map<UUID, PayStructureVersion> versionsById = new HashMap<>();
        for (List<UUID> chunk : chunks(latest.values().stream().map(PeriodHead::getPayStructureVersionId).toList())) {
            versions.findAllById(chunk).forEach(v -> versionsById.put(v.getId(), v));
        }
        Map<UUID, List<VacancyPayComponentValue>> values = new HashMap<>();
        for (List<UUID> chunk : chunks(latest.values().stream().map(PeriodHead::getId).toList())) {
            periodValues.findByVacancyPayStructureIdIn(chunk).forEach(row -> values
                    .computeIfAbsent(row.getVacancyPayStructureId(), k -> new ArrayList<>()).add(row));
        }
        Map<UUID, VacancyPayFacts> facts = new HashMap<>();
        for (List<UUID> chunk : chunks(vacancyIds)) {
            runningVacancies.payFacts(chunk).forEach((id, f) -> facts.put(id, withoutDraftPicks(f)));
        }
        return new Basis(latest, versionsById, values, facts);
    }

    // =================================================================================================================
    // One vacancy
    // =================================================================================================================

    /**
     * One vacancy of a move. Skipped, in this order: no pay terms; no facts; on another Pay Structure; a date not
     * after its latest period's start (append-only: a scheduled change is cancelled first to use an earlier date);
     * already on the target version or a newer one; the new terms' quote refused; a block left after the checks.
     * The date comes before the version so a vacancy with a change already saved from that date or later is told
     * so, even when that change is to the same version.
     */
    private Row moveRow(RunningVacancy vacancy, Target target, Basis basis, Lookups lookups) {
        PeriodHead head = basis.latest().get(vacancy.vacancyId());
        if (head == null) {
            return skip(vacancy, null, null, target.versionId(), target.versionNo(),
                    PayChangeSkipReason.NO_PAY_TERMS, NO_PAY_TERMS_TEXT);
        }
        PayStructureVersion from = basisVersion(head, basis);
        VacancyPayFacts facts = basis.facts().get(vacancy.vacancyId());
        if (facts == null) {
            return skip(vacancy, head, from, target.versionId(), target.versionNo(), PayChangeSkipReason.NOT_RUNNING,
                    NOT_RUNNING_TEXT);
        }
        if (!from.getPayStructureId().equals(target.structureId()) || vacancy.vacancyType() != target.type()) {
            return skip(vacancy, head, from, target.versionId(), target.versionNo(),
                    PayChangeSkipReason.OTHER_STRUCTURE, OTHER_STRUCTURE_TEXT);
        }
        if (!lookups.date.isAfter(head.getEffectiveFrom())) {
            return dateSkip(vacancy, head, from, target.versionId(), target.versionNo());
        }
        if (from.getVersionNo() >= target.versionNo()) {
            String text = from.getVersionNo() == target.versionNo()
                    ? "Already on " + target.type().label() + " version " + target.versionNo() + "."
                    : "On version " + from.getVersionNo() + ", newer than " + target.versionNo() + ".";
            return skip(vacancy, head, from, target.versionId(), target.versionNo(),
                    PayChangeSkipReason.ALREADY_ON_VERSION, text);
        }
        VacancyPayValueCarry.Result carry = VacancyPayValueCarry.move(lookups.spec(from.getId(), target.type()),
                lookups.spec(target.versionId(), target.type()), current(head, basis));
        VacancyPayQuote after;
        try {
            after = payTerms.quoteChange(target.versionId(), facts, carry.picks(), lookups.date);
        } catch (BusinessRuleException e) {
            log.debug("Pay terms move: vacancy {} can't be quoted on version {} from {}: {}", vacancy.vacancyCode(),
                    target.versionNo(), lookups.date, e.getMessage());
            return new Row(vacancy, head.getId(), from.getId(), from.getVersionNo(), target.versionId(),
                    target.versionNo(), PayChangeVacancyRow.Outcome.SKIP, PayChangeSkipReason.QUOTE_REFUSED,
                    refusalText(e), carry.picks(), null, carry.changes(), List.of(), List.of());
        }
        return assessed(vacancy, head, from, target.versionId(), target.versionNo(), facts, carry, after, lookups);
    }

    /**
     * The one vacancy of a lock break, on its own version. Skipped only for no pay terms, no facts or a date not after
     * its latest period's start (the save then refuses with that text); a refused value or quote is thrown as it is.
     */
    private Row breakRow(RunningVacancy vacancy, List<VacancyPayValueCarry.Requested> requested, Basis basis,
                         Lookups lookups) {
        PeriodHead head = basis.latest().get(vacancy.vacancyId());
        if (head == null) {
            return skip(vacancy, null, null, null, null, PayChangeSkipReason.NO_PAY_TERMS, NO_PAY_TERMS_TEXT);
        }
        PayStructureVersion version = basisVersion(head, basis);
        VacancyPayFacts facts = basis.facts().get(vacancy.vacancyId());
        if (facts == null) {
            return skip(vacancy, head, version, version.getId(), version.getVersionNo(),
                    PayChangeSkipReason.NOT_RUNNING, NOT_RUNNING_TEXT);
        }
        if (!lookups.date.isAfter(head.getEffectiveFrom())) {
            return dateSkip(vacancy, head, version, version.getId(), version.getVersionNo());
        }
        VacancyPayValueCarry.Result carry = VacancyPayValueCarry.breakLock(
                lookups.spec(version.getId(), facts.vacancyType()), current(head, basis), requested);
        VacancyPayQuote after = payTerms.quoteChange(version.getId(), facts, carry.picks(), lookups.date);
        return assessed(vacancy, head, version, version.getId(), version.getVersionNo(), facts, carry, after,
                lookups);
    }

    /**
     * The checks of the new terms (plan §18 AW-2) and the vacancy's row: a CHANGE, or a skip with reason
     * {@code BLOCKED} when a block is left. Warnings, in order: the quote's, the minimum-wage rule's, the gross pay
     * cap's, then one per value that lowers pay.
     */
    private Row assessed(RunningVacancy vacancy, PeriodHead head, PayStructureVersion from, UUID toVersionId,
                         int toVersionNo, VacancyPayFacts facts, VacancyPayValueCarry.Result carry,
                         VacancyPayQuote after, Lookups lookups) {
        List<String> blocks = new ArrayList<>(after.blocks());
        List<String> warnings = new ArrayList<>(after.warnings());
        minimumWage(vacancy, facts, after, blocks, warnings, lookups);
        grossPayCap(vacancy, after, blocks, warnings, lookups);
        boolean blocked = !blocks.isEmpty();
        // A changing vacancy's quote is saved with its new period: with the checks it was judged by (no blocks; a
        // minimum-wage failure the current terms already had is a warning; the gross pay cap as at publish), not the
        // raw quote's. The lowered-pay warnings below are the change's, not the quote's: its details keep them.
        VacancyPayQuote judged = blocked ? after : after.withChecks(List.of(), List.copyOf(warnings));
        carry.changes().stream().filter(PayValueChange::lowersPay).map(VacancyPayChangePlanner::lowersPayWarning)
                .forEach(warnings::add);
        return new Row(vacancy, head.getId(), from.getId(), from.getVersionNo(), toVersionId, toVersionNo,
                blocked ? PayChangeVacancyRow.Outcome.SKIP : PayChangeVacancyRow.Outcome.CHANGE,
                blocked ? PayChangeSkipReason.BLOCKED : null, blocked ? String.join("; ", blocks) : null,
                carry.picks(), judged, carry.changes(), blocks, warnings);
    }

    /**
     * Plan §18 AW-2's minimum-wage rule: the new terms' minimum-wage failure refuses them only when the change causes
     * it. When the vacancy's current terms, quoted on the same day, fail the minimum wage too, the failure moves from
     * the blocks to the warnings (the automatic top-up pays its workers the difference). When the current terms pass,
     * or can't be quoted, the block stays: the safe side.
     */
    private void minimumWage(RunningVacancy vacancy, VacancyPayFacts facts, VacancyPayQuote after,
                             List<String> blocks, List<String> warnings, Lookups lookups) {
        VacancyPayQuote.MinimumWageCheck wage = after.minimumWage();
        if (wage == null || !wage.applies() || wage.passed()) {
            return;
        }
        VacancyPayQuote before = lookups.currentTerms(vacancy, facts).quote();
        if (before == null || !belowMinimumWage(before)) {
            return;
        }
        blocks.remove(wage.message());
        warnings.add("Its current terms are already below the minimum wage on " + PayText.date(lookups.date)
                + ", so this isn't refused: the automatic top-up pays its workers the difference. Raise the pay rate"
                + " to clear it.");
    }

    /**
     * The gross pay cap, as at publish ({@code VacancyService.publish}): a Daily or Salary quote's gross pay per day
     * (2 decimals, HALF_UP) above the designation's {@code maxDailyGrossPayCap} is a block when
     * {@code GROSS_PAY_CAP_ENFORCEMENT} on the change date is {@code BLOCK}, else a warning. Fails closed: a
     * designation that can't be found, or the setting with no value on the date, is a block too (publish refuses
     * those cases as well).
     */
    private void grossPayCap(RunningVacancy vacancy, VacancyPayQuote after, List<String> blocks,
                             List<String> warnings, Lookups lookups) {
        if (after.grossPayPerDay() == null) {
            return;
        }
        DesignationSummary designation = lookups.designation(vacancy.designationId());
        if (designation == null) {
            blocks.add("This vacancy's designation can't be found, so its gross pay cap can't be checked.");
            return;
        }
        BigDecimal cap = designation.maxDailyGrossPayCap();
        BigDecimal grossPerDay = after.grossPayPerDay().setScale(2, RoundingMode.HALF_UP);
        if (cap == null || grossPerDay.compareTo(cap) <= 0) {
            return;
        }
        String message = "Gross pay per day (" + grossPerDay
                + ") exceeds this designation's maximum daily gross pay cap (" + cap + ").";
        String enforcement = lookups.capEnforcement();
        if (enforcement == null) {
            blocks.add(message);
            blocks.add("No value for “" + PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT.label() + "” on "
                    + PayText.date(lookups.date) + ".");
        } else if (BLOCK.equals(enforcement)) {
            blocks.add(message);
        } else {
            warnings.add(message + " Allowed because GROSS_PAY_CAP_ENFORCEMENT is WARN.");
        }
    }

    /**
     * The warning of one value change that may lower pay for the vacancy's current workers
     * ({@link PayValueChange#lowersPay}; nothing is enforced: plan §17's lawyer item). A unit change can't be compared
     * number to number, so its warning shows both units and says it may change pay; a dropped component may lower pay
     * (one inside the pay rate only moves pay to the Balance of Pay Rate).
     */
    static String lowersPayWarning(PayValueChange change) {
        String name = change.name();
        boolean hoursUp = change.startsAfterBefore() != null && change.startsAfterAfter() != null
                && change.startsAfterAfter() > change.startsAfterBefore();
        String hours = "starts after " + change.startsAfterAfter() + " h instead of " + change.startsAfterBefore()
                + " h";
        if (change.reason() == PayValueChangeReason.UNIT_CHANGED) {
            String before = change.unitLabelBefore() != null ? change.unitLabelBefore() : change.unitLabel();
            return "This may change " + name + " for the vacancy's current workers: its unit changes, "
                    + PayText.fmtv(change.before()) + unit(before) + " → " + PayText.fmtv(change.after())
                    + unit(change.unitLabel()) + (hoursUp ? ", and it " + hours : "") + ".";
        }
        if (change.reason() == PayValueChangeReason.DROPPED || (change.before() != null && change.after() == null)) {
            return "This may lower pay for the vacancy's current workers: " + name + " is dropped.";
        }
        boolean valueDown = change.before() != null && change.after() != null
                && change.after().compareTo(change.before()) < 0;
        if (!valueDown) {
            return "This lowers pay for the vacancy's current workers: " + name + " " + hours + ".";
        }
        String values = PayText.fmtv(change.before()) + " → " + PayText.fmtv(change.after()) + unit(change.unitLabel());
        return "This lowers " + name + " for the vacancy's current workers: " + values
                + (hoursUp ? ", and it " + hours : "") + ".";
    }

    // =================================================================================================================
    // Money (previews)
    // =================================================================================================================

    /**
     * The money per day of the changing vacancies, exact for the first {@value #MAX_QUOTED} by vacancy code: the new
     * terms' quote minus the current terms' quote, both on the change date, divided by the quote's days for Salary
     * (a month's quote), times the workers assigned today ({@link PayCalculator#MC}); the sums are rounded to 2
     * decimals (HALF_UP) at the end, as {@code MinimumWageMoneyEstimator} does. A vacancy with no worker today adds
     * exactly nothing, so its current terms are not quoted.
     */
    private PayChangeMoney money(List<Row> rows, Basis basis, Lookups lookups) {
        List<Row> changing = rows.stream().filter(Row::changes).toList();
        if (changing.isEmpty()) {
            return new PayChangeMoney(null, null, 0, 0, List.of(NO_MONEY));
        }
        List<Row> quoting = changing.subList(0, Math.min(changing.size(), MAX_QUOTED));
        int leftOut = changing.size() - quoting.size();
        BigDecimal bill = BigDecimal.ZERO;
        BigDecimal wages = BigDecimal.ZERO;
        int quoted = 0;
        int refused = 0;
        int pieceRate = 0;
        String firstRefusal = null;
        for (Row row : quoting) {
            RunningVacancy vacancy = row.vacancy();
            if (vacancy.vacancyType() == PayStructureType.PIECE_RATE) {
                // A Piece Rate quote is one shift making one piece (a vacancy doesn't know its pieces a day), so
                // its difference is not a day's.
                pieceRate++;
                continue;
            }
            int workers = vacancy.activeWorkerIds().size();
            if (workers == 0) {
                quoted++;
                continue;
            }
            CurrentTerms current = lookups.currentTerms(vacancy, basis.facts().get(vacancy.vacancyId()));
            if (current.quote() == null) {
                refused++;
                if (firstRefusal == null) {
                    firstRefusal = vacancy.vacancyCode() + ": " + current.refusal();
                }
                continue;
            }
            quoted++;
            VacancyPayQuote after = row.after();
            BigDecimal quotedDays = vacancy.vacancyType() == PayStructureType.SALARY
                    ? BigDecimal.valueOf(after.assumptions().daysInMonth()) : BigDecimal.ONE;
            BigDecimal times = BigDecimal.valueOf(workers);
            bill = bill.add(perDay(after.totals().grandTotal(), current.quote().totals().grandTotal(), quotedDays,
                    times));
            wages = wages.add(perDay(after.totals().wages(), current.quote().totals().wages(), quotedDays, times));
        }
        if (leftOut > 0) {
            log.info("Pay terms change money: quoting the first {} changing vacancies by code, {} more left out",
                    MAX_QUOTED, leftOut);
        }
        List<String> notes = new ArrayList<>();
        if (quoted > 0) {
            notes.add("Per day: each quoted vacancy's cost quote on " + PayText.date(lookups.date) + " with the new"
                    + " terms minus the quote with its current terms, times the workers assigned to it today (a Salary"
                    + " quote is for a month, so it is divided by the quote's days in the month). A vacancy with no"
                    + " worker today adds nothing. The company bill includes GST. The workers' wages count only the"
                    + " pay lines the Pay Structure counts as wages: a change to any other line doesn't move them.");
        }
        String perEvent = paidPerEvent(changing, lookups);
        if (perEvent != null) {
            notes.add("Not in these figures: " + perEvent + ", paid per event rather than per day (see each"
                    + " vacancy's value changes).");
        }
        if (pieceRate > 0) {
            notes.add(count(pieceRate, "Piece Rate vacancy is", "Piece Rate vacancies are") + " not in the figures:"
                    + " a Piece Rate quote is for one shift making one piece, so its change per day isn't worked out.");
        }
        if (leftOut > 0) {
            notes.add("Only the first " + MAX_QUOTED + " changing vacancies by vacancy code are quoted; "
                    + count(leftOut, "more is", "more are") + " not.");
        }
        if (refused > 0) {
            notes.add(count(refused, "vacancy", "vacancies") + " could not be quoted on "
                    + (refused == 1 ? "its" : "their") + " current terms and " + (refused == 1 ? "is" : "are")
                    + " left out of the figures. " + (refused == 1 ? "" : "The first: ") + firstRefusal);
        }
        return new PayChangeMoney(quoted > 0 ? money(bill) : null, quoted > 0 ? money(wages) : null, quoted,
                changing.size() - quoted, notes);
    }

    /**
     * The changed components the per-day figures can't show, each once with what it is paid per (for example
     * {@code Overtime Pay (per overtime hour)}): the quote is one ordinary shift (a month of them for Salary), so pay
     * for overtime hours, week-off or festival days worked and late cancellations never reaches its totals.
     * {@code null} when there are none.
     */
    private String paidPerEvent(List<Row> changing, Lookups lookups) {
        Set<String> names = new LinkedHashSet<>();
        for (Row row : changing) {
            for (PayValueChange v : row.valueChanges()) {
                UUID versionId = v.after() == null ? row.fromVersionId() : row.toVersionId();
                if (versionId == null) {
                    continue;
                }
                lookups.spec(versionId, row.vacancy().vacancyType()).byId(v.componentId())
                        .map(PayUnits::eventOf)
                        .filter(e -> e != PayEvent.EVERY_SHIFT && e != PayEvent.NIGHT_SHIFT)
                        .ifPresent(e -> names.add(v.name() + " (per " + e.unit() + ")"));
            }
        }
        return names.isEmpty() ? null : String.join(", ", names);
    }

    /** The change from {@code before} to {@code after} for one of the quote's {@code quotedDays}, times the workers. */
    private static BigDecimal perDay(BigDecimal after, BigDecimal before, BigDecimal quotedDays, BigDecimal workers) {
        return after.subtract(before).divide(quotedDays, PayCalculator.MC).multiply(workers, PayCalculator.MC);
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    // =================================================================================================================
    // Plan-wide lookups
    // =================================================================================================================

    /** A vacancy's current terms quoted on the change date, or why they can't be. */
    private record CurrentTerms(VacancyPayQuote quote, String refusal) {
    }

    /**
     * What one plan reads only when needed and shares between its vacancies: the Pay Structure specs (one load per
     * version), the designations and the cap's setting (only when a quote has a gross pay per day, which only Daily
     * and Salary quotes have), and each vacancy's current terms quoted on the date (only for the minimum-wage rule and
     * the money, at most once per vacancy).
     */
    private final class Lookups {

        private final LocalDate date;
        private final Set<UUID> designationIds;
        private final Map<UUID, PayStructureSpec> specs = new HashMap<>();
        private final Map<UUID, CurrentTerms> currentTerms = new HashMap<>();
        private Map<UUID, DesignationSummary> designationsById;
        private boolean capEnforcementRead;
        private String capEnforcement;

        Lookups(LocalDate date, List<RunningVacancy> candidates) {
            this.date = date;
            this.designationIds = candidates.stream().map(RunningVacancy::designationId).filter(Objects::nonNull)
                    .collect(Collectors.toSet());
        }

        PayStructureSpec spec(UUID versionId, PayStructureType type) {
            return specs.computeIfAbsent(versionId, id -> loader.loadSpec(id, type));
        }

        /** The vacancy's designation; {@code null} when it can't be found. Read for every candidate at once. */
        DesignationSummary designation(UUID designationId) {
            if (designationsById == null) {
                designationsById = designationIds.isEmpty() ? Map.of() : designations.getExisting(designationIds);
            }
            return designationId == null ? null : designationsById.get(designationId);
        }

        /** {@code GROSS_PAY_CAP_ENFORCEMENT}'s token on the date; {@code null} when it has no value then. */
        String capEnforcement() {
            if (!capEnforcementRead) {
                capEnforcement = settings.choice(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, date).orElse(null);
                capEnforcementRead = true;
            }
            return capEnforcement;
        }

        CurrentTerms currentTerms(RunningVacancy vacancy, VacancyPayFacts facts) {
            CurrentTerms known = currentTerms.get(vacancy.vacancyId());
            if (known != null) {
                return known;
            }
            CurrentTerms terms;
            try {
                terms = new CurrentTerms(payTerms.quoteLockedAt(vacancy.vacancyId(), facts, date), null);
            } catch (BusinessRuleException e) {
                log.debug("Pay terms change: vacancy {}'s current terms can't be quoted on {}: {}",
                        vacancy.vacancyCode(), date, e.getMessage());
                terms = new CurrentTerms(null, refusalText(e));
            }
            currentTerms.put(vacancy.vacancyId(), terms);
            return terms;
        }
    }

    // =================================================================================================================
    // Helpers
    // =================================================================================================================

    private static Row skip(RunningVacancy vacancy, PeriodHead head, PayStructureVersion from, UUID toVersionId,
                            Integer toVersionNo, PayChangeSkipReason reason, String text) {
        return new Row(vacancy, head == null ? null : head.getId(), from == null ? null : from.getId(),
                from == null ? null : from.getVersionNo(), toVersionId, toVersionNo,
                PayChangeVacancyRow.Outcome.SKIP, reason, text, List.of(), null, List.of(), List.of(), List.of());
    }

    /**
     * The skip of a date not after the vacancy's latest period's start: the period it was published with, or a change
     * already saved from that date or later (cancel it first to use an earlier date).
     */
    private static Row dateSkip(RunningVacancy vacancy, PeriodHead head, PayStructureVersion from, UUID toVersionId,
                                Integer toVersionNo) {
        String start = PayText.date(head.getEffectiveFrom());
        if (head.getChangeKind() == VacancyPayChangeKind.PUBLISH) {
            return skip(vacancy, head, from, toVersionId, toVersionNo, PayChangeSkipReason.DATE_NOT_AFTER_CURRENT,
                    "Its pay terms start on " + start + ": pick a later date.");
        }
        return skip(vacancy, head, from, toVersionId, toVersionNo, PayChangeSkipReason.CHANGE_ALREADY_SCHEDULED,
                "A change from " + start + " is already saved: pick a later date, or cancel that change first.");
    }

    /** The version of a latest period; it always exists (the period's foreign key restricts its deletion). */
    private static PayStructureVersion basisVersion(PeriodHead head, Basis basis) {
        PayStructureVersion version = basis.versions().get(head.getPayStructureVersionId());
        if (version == null) {
            throw new IllegalStateException("The Pay Structure version " + head.getPayStructureVersionId()
                    + " of pay terms period " + head.getId() + " is missing");
        }
        return version;
    }

    /** The values of a vacancy's latest period, as the carry reads them. */
    private static List<VacancyPayValueCarry.Current> current(PeriodHead head, Basis basis) {
        return basis.values().getOrDefault(head.getId(), List.of()).stream()
                .map(row -> new VacancyPayValueCarry.Current(row.getPayComponentId(), row.getValue(),
                        row.getStartsAfterHours()))
                .toList();
    }

    /** The facts without the draft picks: 2e reads the company values from the latest period only. */
    private static VacancyPayFacts withoutDraftPicks(VacancyPayFacts facts) {
        return new VacancyPayFacts(facts.vacancyType(), facts.companyId(), facts.companyAddressId(),
                facts.designationId(), facts.payRate(), facts.shiftStartTime(), facts.shiftEndTime(),
                facts.lunchDurationMinutes(), facts.lunchPaid(), facts.weekOffDays(), facts.overtimeAllowed(),
                List.of(), facts.expectedWorkedShifts(), facts.expectedUnits());
    }

    private static boolean belowMinimumWage(VacancyPayQuote quote) {
        VacancyPayQuote.MinimumWageCheck wage = quote.minimumWage();
        return wage != null && wage.applies() && !wage.passed();
    }

    /** A refused quote in one plain line: its field problems joined with "; ", or else its message. */
    static String refusalText(BusinessRuleException e) {
        List<ApiError.FieldError> errors = e.getFieldErrors();
        if (errors != null && !errors.isEmpty()) {
            return errors.stream().map(ApiError.FieldError::message).collect(Collectors.joining("; "));
        }
        return e.getMessage();
    }

    /** 422 with one field problem, the message being the problem's own. */
    static BusinessRuleException refusal(String field, String message) {
        return new BusinessRuleException(message, List.of(new ApiError.FieldError(field, message)));
    }

    private static String companyName(Map<UUID, CompanySummary> names, UUID companyId) {
        CompanySummary company = companyId == null ? null : names.get(companyId);
        return company == null || company.name() == null ? COMPANY_NOT_FOUND : company.name();
    }

    /** A unit label with its leading space ({@code " (₹ per shift)"}); empty when there is none. */
    private static String unit(String unitLabel) {
        return unitLabel == null || unitLabel.isBlank() ? "" : " " + unitLabel.strip();
    }

    /** {@code 1 vacancy}, {@code 3 vacancies}. */
    static String count(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /** The distinct ids in lists of at most {@value #IN_LIST_CHUNK}, for IN lists. */
    static List<List<UUID>> chunks(Collection<UUID> ids) {
        List<UUID> distinct = new ArrayList<>(new LinkedHashSet<>(ids));
        distinct.remove(null);
        List<List<UUID>> chunks = new ArrayList<>();
        for (int from = 0; from < distinct.size(); from += IN_LIST_CHUNK) {
            chunks.add(distinct.subList(from, Math.min(distinct.size(), from + IN_LIST_CHUNK)));
        }
        return chunks;
    }
}
