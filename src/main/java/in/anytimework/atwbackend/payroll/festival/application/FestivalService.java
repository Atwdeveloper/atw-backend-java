package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalCalendarChangedEvent;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeSavedEvent;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.festival.domain.FestivalChangeAction;
import in.anytimework.atwbackend.payroll.festival.domain.FestivalScope;
import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestival;
import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestivalChange;
import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestivalChangeRepository;
import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestivalRepository;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The company festival calendar's admin side (payroll redesign step 2f, plan §18 AY): list, read, add, change and
 * delete. ATW admins enter festivals for the company (there is no company portal yet).
 *
 * <ul>
 *   <li><b>Dates (AY-4):</b> a festival is dated tomorrow or later (India time, the application clock's zone). It can
 *       be changed or deleted until the day before its date; from its date it is locked, so crediting never sees a
 *       festival change after its day has started.</li>
 *   <li><b>Scope (AY-2):</b> ALL, SITE (the company's addresses) or VACANCY (published vacancies of the company that run
 *       on the date). No vacancy is covered by two active festivals on one date: on a date a company has either one ALL
 *       festival, or SITE and VACANCY festivals that share no address and no vacancy, and no VACANCY festival covers a
 *       vacancy at an address a SITE festival of that date covers. The check runs under a per-company lock
 *       ({@link PayrollFestivalRepository#lockCompanyCalendar}), so two saves at the same moment can't both pass it.</li>
 *   <li><b>The multiplier (AY-3):</b> refused when it is outside the Festival Pay limits of any running vacancy it
 *       covers on its date (from that vacancy's pay terms in force on the date), listing them; a covered vacancy whose
 *       version has Festival Pay switched off only warns. Nothing is clamped.</li>
 *   <li><b>History and notices (AY-1, AY-11):</b> each add, change and delete saves a {@link PayrollFestivalChange} with
 *       the change in plain lines, and publishes {@link PayrollChangeSavedEvent} ({@link ChangeSourceKind#FESTIVAL})
 *       for the company owner's email and {@link FestivalCalendarChangedEvent} for attendance's Earned Leave
 *       (AY-6), both in the saving transaction.</li>
 * </ul>
 */
@Service
public class FestivalService {

    /** The list's sort keys. */
    static final Set<String> ALLOWED_SORT = Set.of("festivalDate", "name", "multiplier", "createdAt", "updatedAt");

    private static final DateTimeFormatter NOTICE_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final PayrollFestivalRepository festivals;
    private final PayrollFestivalChangeRepository changes;
    private final CompanyLookupService companies;
    private final RunningVacancyLookup runningVacancies;
    private final PayRulesReader payRules;
    private final AdminActorLookupService adminActors;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public FestivalService(PayrollFestivalRepository festivals, PayrollFestivalChangeRepository changes,
                           CompanyLookupService companies, RunningVacancyLookup runningVacancies,
                           PayRulesReader payRules, AdminActorLookupService adminActors,
                           ApplicationEventPublisher events, Clock clock) {
        this.festivals = festivals;
        this.changes = changes;
        this.companies = companies;
        this.runningVacancies = runningVacancies;
        this.payRules = payRules;
        this.adminActors = adminActors;
        this.events = events;
        this.clock = clock;
    }

    // ================================================================================================== reads

    /** The festivals matching {@code criteria}, a page at a time; the sort keys are {@link #ALLOWED_SORT}. */
    @Transactional(readOnly = true)
    public PageResponse<FestivalView> list(FestivalSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        FestivalSearchCriteria c = criteria == null ? new FestivalSearchCriteria(null, null, null, null) : criteria;
        Page<PayrollFestival> page = festivals.findAll(specification(c), pageable);
        Map<UUID, String> companyNames = companyNames(page.getContent().stream().map(PayrollFestival::getCompanyId)
                .collect(Collectors.toSet()));
        Map<UUID, String> adminNames = adminNames(page.getContent());
        LocalDate tomorrow = tomorrow();
        return PageResponse.from(page.map(f -> toView(f, companyNames, adminNames, tomorrow)));
    }

    /**
     * One festival with its history and the running vacancies it covers on its date.
     *
     * @throws ResourceNotFoundException when it doesn't exist
     */
    @Transactional(readOnly = true)
    public FestivalDetailView get(UUID id) {
        PayrollFestival festival = festivals.findById(Objects.requireNonNull(id, "id"))
                .orElseThrow(() -> notFound(id));
        List<PayrollFestivalChange> history = changes.findByFestivalIdOrderByCreatedAtAsc(id);
        Set<UUID> adminIds = new HashSet<>(adminIdsOf(festival));
        history.forEach(h -> addIfPresent(adminIds, h.getChangedByAdminId()));
        Map<UUID, String> names = adminActors.findNames(adminIds);
        List<CoveredVacancy> covered = festival.isActive()
                ? covered(festival.getCompanyId(), festival.details(),
                runningVacancies.findPublishedRunningOfCompany(festival.getCompanyId(), festival.getFestivalDate()))
                : List.of();
        List<FestivalHistoryRow> rows = history.stream()
                .map(h -> new FestivalHistoryRow(h.getId(), h.getAction(), h.getFestivalDate(), h.getTitle(),
                        h.lineList(), actor(h.getChangedByAdminId(), names), h.getCreatedAt()))
                .toList();
        return new FestivalDetailView(toView(festival, companyNames(Set.of(festival.getCompanyId())), names,
                tomorrow()), covered, rows);
    }

    // ================================================================================================== writes

    /**
     * Adds a festival (see the class Javadoc for the rules).
     *
     * @param adminId who adds it; {@code null} for the system
     * @throws BusinessRuleException with one field error per problem
     */
    @Transactional
    public FestivalSaveResult create(FestivalCommand command, UUID adminId) {
        Objects.requireNonNull(command, "command");
        List<ApiError.FieldError> problems = new ArrayList<>();
        if (command.companyId() == null) {
            problems.add(new ApiError.FieldError("companyId", "Choose the company."));
        } else if (!companies.exists(command.companyId())) {
            problems.add(new ApiError.FieldError("companyId", "No company has this id."));
        }
        if (!problems.isEmpty()) {
            throw refused(problems);
        }
        UUID companyId = command.companyId();
        festivals.lockCompanyCalendar(companyId);
        Checked checked = check(companyId, command, null, problems);
        PayrollFestival festival = festivals.save(PayrollFestival.add(companyId, checked.details(), adminId));
        PayrollFestivalChange change = changes.save(PayrollFestivalChange.of(festival.getId(),
                FestivalChangeAction.ADDED, festival.getFestivalDate(), "Festival added: " + festival.getName(),
                addedLines(checked.details(), checked.running()), adminId));
        publish(change, companyId, Set.of(festival.getFestivalDate()));
        return saved(festival, true, checked);
    }

    /**
     * Changes a festival: active, and dated tomorrow or later, moved to a date that is tomorrow or later too. The company
     * can't change. Sending it exactly as it is saves nothing and sends no notice ({@code changed = false}).
     *
     * @throws ResourceNotFoundException when it doesn't exist
     * @throws BusinessRuleException     with one field error per problem
     */
    @Transactional
    public FestivalSaveResult update(UUID id, FestivalCommand command, UUID adminId) {
        Objects.requireNonNull(command, "command");
        UUID companyId = festivals.findById(Objects.requireNonNull(id, "id")).orElseThrow(() -> notFound(id))
                .getCompanyId();
        festivals.lockCompanyCalendar(companyId); // the lock order: the company's calendar, then the row
        PayrollFestival festival = festivals.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
        requireEditable(festival, "changed");
        List<ApiError.FieldError> problems = new ArrayList<>();
        if (command.companyId() != null && !command.companyId().equals(companyId)) {
            problems.add(new ApiError.FieldError("companyId",
                    "A festival can't move to another company: delete it and add it to the other company."));
        }
        Checked checked = check(companyId, command, festival.getId(), problems);
        PayrollFestival.Details before = festival.details();
        if (sameShape(before, checked.details())) {
            return saved(festival, false, checked);
        }
        List<String> lines = changedLines(before, checked.details(), checked.running());
        festival.change(checked.details(), adminId);
        festivals.saveAndFlush(festival);
        PayrollFestivalChange change = changes.save(PayrollFestivalChange.of(festival.getId(),
                FestivalChangeAction.CHANGED, festival.getFestivalDate(), "Festival changed: " + festival.getName(),
                lines, adminId));
        Set<LocalDate> dates = new LinkedHashSet<>(List.of(before.date(), festival.getFestivalDate()));
        publish(change, companyId, dates);
        return saved(festival, true, checked);
    }

    /**
     * Deletes a festival before its date (final). Its row, history and notices stay.
     *
     * @throws ResourceNotFoundException when it doesn't exist
     * @throws BusinessRuleException     when it is deleted already or its date has started
     */
    @Transactional
    public FestivalView delete(UUID id, UUID adminId) {
        UUID companyId = festivals.findById(Objects.requireNonNull(id, "id")).orElseThrow(() -> notFound(id))
                .getCompanyId();
        festivals.lockCompanyCalendar(companyId);
        PayrollFestival festival = festivals.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
        requireEditable(festival, "deleted");
        festival.delete(adminId, clock.instant());
        festivals.saveAndFlush(festival);
        PayrollFestivalChange change = changes.save(PayrollFestivalChange.of(festival.getId(),
                FestivalChangeAction.DELETED, festival.getFestivalDate(), "Festival deleted: " + festival.getName(),
                List.of(festival.getName() + " on " + noticeDate(festival.getFestivalDate()) + " ("
                                + FestivalPayLimits.times(festival.getMultiplier()) + ") is no longer a festival: that day is"
                                + " an ordinary working day."), adminId));
        publish(change, companyId, Set.of(festival.getFestivalDate()));
        return toView(festival, companyNames(Set.of(companyId)), adminNames(List.of(festival)), tomorrow());
    }

    // ================================================================================================== checks

    /** A command that passed every check, with the running vacancies the checks read and what they found. */
    private record Checked(PayrollFestival.Details details, List<RunningVacancy> running,
                           List<CoveredVacancy> covered, List<String> warnings) {
    }

    /**
     * Every check of a festival's fields, then (only when they pass) the overlap and the multiplier against the covered
     * vacancies' limits. Run under the company's calendar lock.
     *
     * @param selfId the festival being changed (left out of the overlap check); {@code null} when adding
     * @throws BusinessRuleException with every problem found
     */
    private Checked check(UUID companyId, FestivalCommand command, UUID selfId, List<ApiError.FieldError> problems) {
        LocalDate tomorrow = tomorrow();
        LocalDate date = command.date();
        if (date == null) {
            problems.add(new ApiError.FieldError("date", "Choose the festival's date."));
        } else if (date.isBefore(tomorrow)) {
            problems.add(new ApiError.FieldError("date", "A festival is dated tomorrow or later (India time): "
                    + PayText.date(date) + " has already started."));
        }
        String name = PayText.cleanName(command.name());
        if (name.isEmpty()) {
            problems.add(new ApiError.FieldError("name", "Enter the festival's name."));
        } else if (name.length() > PayrollFestival.NAME_MAX_LENGTH) {
            problems.add(new ApiError.FieldError("name", "A festival's name is at most "
                    + PayrollFestival.NAME_MAX_LENGTH + " characters."));
        }
        BigDecimal multiplier = command.multiplier();
        if (multiplier == null) {
            problems.add(new ApiError.FieldError("multiplier", "Enter the Festival Pay multiplier."));
        } else if (multiplier.compareTo(BigDecimal.ONE) < 0) {
            problems.add(new ApiError.FieldError("multiplier", "The multiplier is at least 1×: a festival never pays"
                    + " less than the day."));
        } else if (multiplier.compareTo(PayrollFestival.MULTIPLIER_MAX) > 0) {
            problems.add(new ApiError.FieldError("multiplier", "The multiplier is below 100×."));
        } else if (Math.max(multiplier.stripTrailingZeros().scale(), 0) > PayrollFestival.MULTIPLIER_SCALE) {
            problems.add(new ApiError.FieldError("multiplier", "The multiplier has at most "
                    + PayrollFestival.MULTIPLIER_SCALE + " decimals."));
        }
        FestivalScope scope = command.scope();
        if (scope == null) {
            problems.add(new ApiError.FieldError("scope", "Choose what the festival covers: ALL, SITE or VACANCY."));
        }
        Set<UUID> siteIds = ids(command.siteIds(), "siteIds", problems);
        Set<UUID> vacancyIds = ids(command.vacancyIds(), "vacancyIds", problems);
        if (scope == FestivalScope.SITE && siteIds.isEmpty()) {
            problems.add(new ApiError.FieldError("siteIds", "Choose at least one company address."));
        }
        if (scope != FestivalScope.SITE && !siteIds.isEmpty()) {
            problems.add(new ApiError.FieldError("siteIds", "Only a SITE festival lists addresses."));
        }
        if (scope == FestivalScope.VACANCY && vacancyIds.isEmpty()) {
            problems.add(new ApiError.FieldError("vacancyIds", "Choose at least one vacancy."));
        }
        if (scope != FestivalScope.VACANCY && !vacancyIds.isEmpty()) {
            problems.add(new ApiError.FieldError("vacancyIds", "Only a VACANCY festival lists vacancies."));
        }
        int i = 0;
        for (UUID siteId : command.siteIds()) {
            if (siteId != null && scope == FestivalScope.SITE && !companies.addressBelongsToCompany(companyId, siteId)) {
                problems.add(new ApiError.FieldError("siteIds[" + i + "]", siteId + " is not an address of this"
                        + " company."));
            }
            i++;
        }
        List<RunningVacancy> running = date == null ? List.of()
                : runningVacancies.findPublishedRunningOfCompany(companyId, date).stream()
                .filter(v -> !v.startDate().isAfter(date))
                .toList();
        Set<UUID> runningIds = running.stream().map(RunningVacancy::vacancyId).collect(Collectors.toSet());
        i = 0;
        for (UUID vacancyId : command.vacancyIds()) {
            if (vacancyId != null && scope == FestivalScope.VACANCY && date != null && !runningIds.contains(vacancyId)) {
                problems.add(new ApiError.FieldError("vacancyIds[" + i + "]", vacancyId + " is not a published"
                        + " vacancy of this company that runs on " + PayText.date(date) + "."));
            }
            i++;
        }
        if (!problems.isEmpty()) {
            throw refused(problems);
        }

        PayrollFestival.Details details = new PayrollFestival.Details(date, name, multiplier, scope, siteIds,
                vacancyIds);
        requireNoOverlap(companyId, details, selfId, running, problems);
        List<CoveredVacancy> covered = covered(companyId, details, running);
        List<String> outside = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (CoveredVacancy v : covered) {
            if (!v.festivalPayActive()) {
                warnings.add(v.vacancyCode() + " pays no Festival Pay: its pay terms on " + PayText.date(date)
                        + " have Festival Pay switched off. A Salary worker is still paid the day.");
            } else if (multiplier.compareTo(v.lowerLimit()) < 0 || multiplier.compareTo(v.upperLimit()) > 0) {
                outside.add(v.vacancyCode() + " (" + FestivalPayLimits.text(v.lowerLimit(), v.upperLimit()) + ")");
            }
        }
        if (!outside.isEmpty()) {
            problems.add(new ApiError.FieldError("multiplier", FestivalPayLimits.times(multiplier)
                    + " is outside the Festival Pay limits of " + String.join(", ", outside)
                    + ". Choose a multiplier every covered vacancy allows, or cover fewer vacancies."));
            throw refused(problems);
        }
        return new Checked(details, running, covered, List.copyOf(warnings));
    }

    /**
     * No vacancy covered by two active festivals on one date (AY-2): see the class Javadoc for the rule.
     *
     * @param running the company's vacancies running on the date (their addresses decide a SITE against a VACANCY)
     */
    private void requireNoOverlap(UUID companyId, PayrollFestival.Details details, UUID selfId,
                                  List<RunningVacancy> running, List<ApiError.FieldError> problems) {
        Map<UUID, UUID> addressOf = new HashMap<>();
        running.forEach(v -> addressOf.put(v.vacancyId(), v.companyAddressId()));
        for (PayrollFestival other : festivals.findActiveBetween(companyId, details.date(), details.date())) {
            if (other.getId().equals(selfId)) {
                continue;
            }
            if (overlaps(details, other.details(), addressOf)) {
                problems.add(new ApiError.FieldError("scope", "“" + other.getName() + "” is already a festival on "
                        + PayText.date(details.date()) + " for " + scopeText(other.details(), running)
                        + ": a vacancy can have only one festival a day."));
                throw refused(problems);
            }
        }
    }

    static boolean overlaps(PayrollFestival.Details a, PayrollFestival.Details b, Map<UUID, UUID> addressOf) {
        if (a.scope() == FestivalScope.ALL || b.scope() == FestivalScope.ALL) {
            return true;
        }
        if (a.scope() == b.scope()) {
            Set<UUID> mine = a.scope() == FestivalScope.SITE ? a.siteIds() : a.vacancyIds();
            Set<UUID> theirs = b.scope() == FestivalScope.SITE ? b.siteIds() : b.vacancyIds();
            return mine.stream().anyMatch(theirs::contains);
        }
        PayrollFestival.Details site = a.scope() == FestivalScope.SITE ? a : b;
        PayrollFestival.Details vacancy = a.scope() == FestivalScope.VACANCY ? a : b;
        return vacancy.vacancyIds().stream().map(addressOf::get).filter(Objects::nonNull)
                .anyMatch(site.siteIds()::contains);
    }

    /** The running vacancies {@code details} covers on its date, by code, with their Festival Pay limits that day. */
    private List<CoveredVacancy> covered(UUID companyId, PayrollFestival.Details details, List<RunningVacancy> running) {
        List<CoveredVacancy> covered = new ArrayList<>();
        for (RunningVacancy v : running) {
            if (!companyId.equals(v.companyId()) || v.startDate().isAfter(details.date())
                    || !details.covers(v.vacancyId(), v.companyAddressId())) {
                continue;
            }
            Optional<FestivalPayLimits> limits = payRules.lockedTerms(v.vacancyId(), v.vacancyType(), details.date())
                    .flatMap(terms -> FestivalPayLimits.of(terms.spec()));
            covered.add(new CoveredVacancy(v.vacancyId(), v.vacancyCode(), v.startDate(), v.endDate(),
                    limits.isPresent(), limits.map(FestivalPayLimits::lower).orElse(null),
                    limits.map(FestivalPayLimits::upper).orElse(null), v.activeWorkerIds().size()));
        }
        covered.sort(Comparator.comparing(CoveredVacancy::vacancyCode, Comparator.nullsLast(Comparator.naturalOrder())));
        return covered;
    }

    private void requireEditable(PayrollFestival festival, String action) {
        if (!festival.isActive()) {
            throw new BusinessRuleException("This festival was deleted, so it can't be " + action + ".");
        }
        if (festival.getFestivalDate().isBefore(tomorrow())) {
            throw new BusinessRuleException("“" + festival.getName() + "” on " + PayText.date(festival.getFestivalDate())
                    + " can't be " + action + ": a festival is locked from its date (India time).");
        }
    }

    /** The ids of one list, without repeats; a {@code null} id is a problem. */
    private static Set<UUID> ids(List<UUID> ids, String field, List<ApiError.FieldError> problems) {
        Set<UUID> unique = new LinkedHashSet<>();
        for (int i = 0; i < ids.size(); i++) {
            UUID id = ids.get(i);
            if (id == null) {
                problems.add(new ApiError.FieldError(field + "[" + i + "]", "Choose an id."));
            } else if (!unique.add(id)) {
                problems.add(new ApiError.FieldError(field + "[" + i + "]", id + " is listed twice."));
            }
        }
        return unique;
    }

    private static boolean sameShape(PayrollFestival.Details a, PayrollFestival.Details b) {
        return a.date().equals(b.date()) && a.name().equals(b.name()) && a.multiplier().compareTo(b.multiplier()) == 0
                && a.scope() == b.scope() && a.siteIds().equals(b.siteIds()) && a.vacancyIds().equals(b.vacancyIds());
    }

    // ================================================================================================== notices

    static List<String> addedLines(PayrollFestival.Details d, List<RunningVacancy> running) {
        return List.of(
                d.name() + " on " + noticeDate(d.date()) + ": work that day is paid the day plus Festival Pay at "
                        + FestivalPayLimits.times(d.multiplier()) + ".",
                "Covers: " + scopeText(d, running) + ".",
                "A Salary worker is paid the day whether or not they come; other workers are paid only if they work.");
    }

    static List<String> changedLines(PayrollFestival.Details before, PayrollFestival.Details after,
                                     List<RunningVacancy> running) {
        List<String> lines = new ArrayList<>();
        if (!before.date().equals(after.date())) {
            lines.add("Date: " + noticeDate(before.date()) + " → " + noticeDate(after.date()));
        }
        if (!before.name().equals(after.name())) {
            lines.add("Name: " + before.name() + " → " + after.name());
        }
        if (before.multiplier().compareTo(after.multiplier()) != 0) {
            lines.add("Festival Pay: " + FestivalPayLimits.times(before.multiplier()) + " → "
                    + FestivalPayLimits.times(after.multiplier()));
        }
        String beforeScope = scopeText(before, running);
        String afterScope = scopeText(after, running);
        if (before.scope() != after.scope() || !before.siteIds().equals(after.siteIds())
                || !before.vacancyIds().equals(after.vacancyIds())) {
            lines.add("Covers: " + beforeScope + " → " + afterScope);
        }
        if (lines.isEmpty()) {
            lines.add(after.name() + " on " + noticeDate(after.date()) + " was saved again with no change.");
        }
        return lines;
    }

    /** What a festival covers, in the company's words: "all your vacancies", "the vacancies at 2 of your addresses"… */
    static String scopeText(PayrollFestival.Details d, List<RunningVacancy> running) {
        return switch (d.scope()) {
            case ALL -> "all your vacancies";
            case SITE -> d.siteIds().size() == 1 ? "the vacancies at 1 of your addresses"
                    : "the vacancies at " + d.siteIds().size() + " of your addresses";
            case VACANCY -> {
                Map<UUID, String> codes = new HashMap<>();
                running.forEach(v -> codes.put(v.vacancyId(), v.vacancyCode()));
                List<String> named = d.vacancyIds().stream().map(id -> codes.getOrDefault(id, null))
                        .filter(Objects::nonNull).sorted().toList();
                yield named.size() == d.vacancyIds().size() ? "vacancies " + String.join(", ", named)
                        : d.vacancyIds().size() + (d.vacancyIds().size() == 1 ? " vacancy" : " vacancies");
            }
        };
    }

    static String noticeDate(LocalDate date) {
        return NOTICE_DATE.format(date);
    }

    private void publish(PayrollFestivalChange change, UUID companyId, Set<LocalDate> dates) {
        events.publishEvent(new PayrollChangeSavedEvent(ChangeSourceKind.FESTIVAL, change.getId()));
        events.publishEvent(new FestivalCalendarChangedEvent(change.getId(), companyId, dates));
    }

    // ================================================================================================== views

    private FestivalSaveResult saved(PayrollFestival festival, boolean changed, Checked checked) {
        FestivalView view = toView(festival, companyNames(Set.of(festival.getCompanyId())),
                adminNames(List.of(festival)), tomorrow());
        return new FestivalSaveResult(view, changed, checked.covered(), checked.warnings());
    }

    private FestivalView toView(PayrollFestival f, Map<UUID, String> companyNames, Map<UUID, String> adminNames,
                                LocalDate tomorrow) {
        return new FestivalView(f.getId(), f.getCompanyId(), companyNames.get(f.getCompanyId()), f.getFestivalDate(),
                f.getName(), f.getMultiplier(), f.getScope(), sorted(f.getSiteIds()), sorted(f.getVacancyIds()),
                f.getStatus(), f.isActive() && !f.getFestivalDate().isBefore(tomorrow),
                actor(f.getCreatedByAdminId(), adminNames), f.getCreatedAt(), actor(f.getUpdatedByAdminId(), adminNames),
                f.getUpdatedAt(), actor(f.getDeletedByAdminId(), adminNames), f.getDeletedAt());
    }

    private static List<UUID> sorted(Set<UUID> ids) {
        return ids.stream().sorted().toList();
    }

    private Map<UUID, String> companyNames(Set<UUID> companyIds) {
        if (companyIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> names = new HashMap<>();
        companies.getExisting(companyIds).forEach((id, summary) -> names.put(id, nameOf(summary)));
        return names;
    }

    private static String nameOf(CompanySummary summary) {
        return summary == null ? null : summary.name();
    }

    private Map<UUID, String> adminNames(List<PayrollFestival> rows) {
        Set<UUID> ids = new HashSet<>();
        rows.forEach(f -> ids.addAll(adminIdsOf(f)));
        return ids.isEmpty() ? Map.of() : adminActors.findNames(ids);
    }

    private static Set<UUID> adminIdsOf(PayrollFestival f) {
        Set<UUID> ids = new HashSet<>();
        addIfPresent(ids, f.getCreatedByAdminId());
        addIfPresent(ids, f.getUpdatedByAdminId());
        addIfPresent(ids, f.getDeletedByAdminId());
        return ids;
    }

    private static void addIfPresent(Set<UUID> ids, UUID id) {
        if (id != null) {
            ids.add(id);
        }
    }

    private static ActorRef actor(UUID adminId, Map<UUID, String> names) {
        return adminId == null ? null : ActorRefs.fromAdminId(adminId, names);
    }

    private static Specification<PayrollFestival> specification(FestivalSearchCriteria c) {
        return Stream.<Specification<PayrollFestival>>of(
                        c.companyId() == null ? null : (root, q, cb) -> cb.equal(root.get("companyId"), c.companyId()),
                        c.from() == null ? null
                                : (root, q, cb) -> cb.greaterThanOrEqualTo(root.get("festivalDate"), c.from()),
                        c.to() == null ? null : (root, q, cb) -> cb.lessThanOrEqualTo(root.get("festivalDate"), c.to()),
                        c.status() == null ? null : (root, q, cb) -> cb.equal(root.get("status"), c.status()))
                .filter(Objects::nonNull)
                .reduce(Specification::and)
                .orElse((root, q, cb) -> cb.conjunction());
    }

    private LocalDate tomorrow() {
        return LocalDate.now(clock).plusDays(1);
    }

    private static ResourceNotFoundException notFound(UUID id) {
        return new ResourceNotFoundException("No festival has the id " + id + ".");
    }

    private static BusinessRuleException refused(List<ApiError.FieldError> problems) {
        return new BusinessRuleException(problems.size() == 1 ? problems.get(0).message()
                : "The festival can't be saved: " + problems.size() + " problems.", List.copyOf(problems));
    }
}
