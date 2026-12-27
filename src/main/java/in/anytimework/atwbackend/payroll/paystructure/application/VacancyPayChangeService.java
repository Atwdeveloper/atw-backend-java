package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactService;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeWithdrawnEvent;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangePlanner.Listing;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangePlanner.Plan;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangePlanner.Row;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChange;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository.PeriodHead;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The Super Admin's pay terms changes of running vacancies (payroll redesign step 2e, plan §18 AW-1 to AW-4): move one
 * vacancy, or every running vacancy of a type, to a newer ACTIVE Pay Structure version, or break one vacancy's lock to
 * set some company values, from a date; each with a preview; and cancel a saved change before its date.
 *
 * <p><b>Flow:</b> {@code AdminVacancyPayChangeController} → this service → {@link VacancyPayChangePlanner} (what the
 * change would do, read only) → {@link VacancyPayChangeWriter} (the save) → PostgreSQL. A change touches only payroll's
 * locked terms (a new pay terms period per vacancy from the date): the vacancy's own fields (pay rate, shift, dates)
 * stay. Earlier days keep the old period, so credits before the date never change.</p>
 *
 * <p><b>Transactions.</b> The previews are read-only and save nothing; a preview is never needed before a save, which
 * plans everything again in its own transaction and saves only the vacancies that still pass. A save or a cancel is one
 * transaction (all or nothing) serialised with every other one by an advisory lock
 * ({@link VacancyPayChangeRepository#lockChanges}).</p>
 *
 * <p><b>Notices.</b> A save publishes {@code PayrollChangeSavedEvent} and a cancel
 * {@link PayrollChangeWithdrawnEvent} in their transaction (source {@code VACANCY_PAY_CHANGE}, the change row's id), so
 * payroll's change notices email the companies once it commits (step 2d; owner decision AW-3). The reason is internal:
 * it is kept on the change and its periods, never emailed.</p>
 *
 * <p><b>Nothing depends on this service</b> (the change notices read saved changes through
 * {@link VacancyPayChangeQueryService}), so it may use the impact counts and the pay terms quotes without closing a
 * cycle of constructor dependencies.</p>
 */
@Service
public class VacancyPayChangeService {

    /** A save or a cancel without a reason (2d's rule, worded for a pay terms change). */
    static final String REASON_REQUIRED = "Enter a reason: it is saved with the change.";

    /** A scope and a vacancy id that don't fit together (400). */
    static final String SCOPE_SHAPE = "Send vacancyId for scope VACANCY, and none for scope TYPE.";

    /** The preview's first note. */
    static final String PREVIEW_RECHECK = "Saving runs every check again and saves only the vacancies that still pass.";

    /** The preview's second note (owner decision AW-3: no worker channel yet). */
    static final String PREVIEW_WORKERS = "Workers aren't messaged yet (no worker app or SMS template): saving records"
            + " the workers to tell.";

    /** The most values one lock break sets (build choice: 1 to 20 values make one period). */
    static final int MAX_BREAK_VALUES = 20;

    /** The most vacancy codes a cancel's "later change" refusal names. */
    private static final int MAX_CODES_NAMED = 10;

    private static final Logger log = LoggerFactory.getLogger(VacancyPayChangeService.class);

    private final VacancyPayChangePlanner planner;
    private final VacancyPayChangeWriter writer;
    private final VacancyPayChangeRepository changes;
    private final VacancyPayStructureRepository periods;
    private final PayStructureLoader loader;
    private final ChangeImpactService changeImpact;
    private final VacancyPayChangeQueryService queries;
    private final ApplicationEventPublisher events;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public VacancyPayChangeService(VacancyPayChangePlanner planner, VacancyPayChangeWriter writer,
                                   VacancyPayChangeRepository changes, VacancyPayStructureRepository periods,
                                   PayStructureLoader loader, ChangeImpactService changeImpact,
                                   VacancyPayChangeQueryService queries, ApplicationEventPublisher events,
                                   ObjectMapper objectMapper, Clock clock) {
        this.planner = planner;
        this.writer = writer;
        this.changes = changes;
        this.periods = periods;
        this.loader = loader;
        this.changeImpact = changeImpact;
        this.queries = queries;
        this.events = events;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // =================================================================================================================
    // Move
    // =================================================================================================================

    /**
     * What a move would do (see {@link PayChangePreviewView}). Saves nothing; the reason is not needed.
     *
     * @throws ValidationException       (400) when the scope and the vacancy id don't fit together
     * @throws BusinessRuleException     (422) when the date is not after today, the version is a draft or starts after
     *                                   the date, or the one vacancy isn't running on the date
     * @throws ResourceNotFoundException (404) when the version doesn't exist, or the one vacancy has no pay terms
     */
    @Transactional(readOnly = true)
    public PayChangePreviewView previewMove(MovePayTermsCommand command) {
        checkShape(command);
        return preview(planner.planMove(command, loader.today(), true));
    }

    /**
     * Saves a move: plans it again and saves the vacancies that still pass, in one transaction (see
     * {@link VacancyPayChangeWriter}).
     *
     * @param adminId the Super Admin saving it
     * @throws ValidationException       (400) as the preview
     * @throws BusinessRuleException     (422) as the preview, plus: no reason; for one vacancy, its skip (field
     *                                   {@code effectiveFrom} or {@code payStructureVersionId}, or one field problem
     *                                   per block); for a type, when no vacancy can move
     * @throws ResourceNotFoundException (404) as the preview
     * @throws in.anytimework.atwbackend.shared.exception.ConflictException (409) when the vacancy's pay terms changed
     *                                   while saving (for a type: every vacancy's)
     */
    @Transactional
    public PayChangeResultView move(MovePayTermsCommand command, UUID adminId) {
        checkShape(command);
        String reason = checkSave(command.reason(), command.effectiveFrom());
        Plan plan = planner.planMove(command, loader.today(), false);
        refuseIfNothingChanges(plan);
        return writer.write(plan, adminId, reason);
    }

    // =================================================================================================================
    // Lock break
    // =================================================================================================================

    /**
     * What a lock break would do (see {@link PayChangePreviewView}). Saves nothing; the reason is not needed.
     *
     * @throws ValidationException       (400) when the vacancy, the date or the values are missing, or more than
     *                                   {@value #MAX_BREAK_VALUES} values are sent
     * @throws BusinessRuleException     (422) when the date is not after today, the vacancy isn't running on the date,
     *                                   a value can't be set (fields
     *                                   {@code values[i].componentId|value|startsAfterHours}) or the new terms can't
     *                                   be quoted
     * @throws ResourceNotFoundException (404) when the vacancy has no pay terms
     */
    @Transactional(readOnly = true)
    public PayChangePreviewView previewBreak(BreakLockCommand command) {
        checkShape(command);
        return preview(planner.planBreak(command, loader.today(), true));
    }

    /**
     * Saves a lock break: plans it again and saves its one period, in one transaction (see
     * {@link VacancyPayChangeWriter}).
     *
     * @param adminId the Super Admin saving it
     * @throws BusinessRuleException (422) as the preview, plus: no reason; the date not after the vacancy's latest
     *                               period's start, or a change already saved from that date or later (field
     *                               {@code effectiveFrom}); a block (one field problem each)
     * @throws in.anytimework.atwbackend.shared.exception.ConflictException (409) when the vacancy's pay terms changed
     *                               while saving
     */
    @Transactional
    public PayChangeResultView breakLock(BreakLockCommand command, UUID adminId) {
        checkShape(command);
        String reason = checkSave(command.reason(), command.effectiveFrom());
        Plan plan = planner.planBreak(command, loader.today(), false);
        refuseIfNothingChanges(plan);
        return writer.write(plan, adminId, reason);
    }

    // =================================================================================================================
    // Cancel
    // =================================================================================================================

    /**
     * Cancels a saved change before its date (owner decision AW-4): its periods are deleted (they were never used for
     * pay: credits are made only after a shift ends, for its own date, and the date is still ahead), the change row
     * stays with status CANCELLED (who, when, why), and {@link PayrollChangeWithdrawnEvent} is published in this
     * transaction so the companies told about it hear it is withdrawn. Serialised with every save and cancel, so a
     * later change can't be saved while this one is checked.
     *
     * @param adminId the Super Admin cancelling it
     * @return the change, as {@code GET .../pay-terms/changes/{changeId}} shows it
     * @throws ResourceNotFoundException (404) when no change has this id
     * @throws BusinessRuleException     (422) without a reason, when it is already cancelled, when its date has come,
     *                                   or when a later change is saved for one of its vacancies (cancel that first)
     */
    @Transactional
    public PayChangeView cancel(UUID changeId, String reason, UUID adminId) {
        Objects.requireNonNull(changeId, "changeId");
        List<ApiError.FieldError> problems = new ArrayList<>();
        String cleanReason = cleanReason(reason, problems);
        PayStructureRefusals.throwIfAny(problems);
        changes.lockChanges();
        VacancyPayChange change = changes.findById(changeId)
                .orElseThrow(() -> new ResourceNotFoundException("No pay terms change " + changeId + "."));
        if (change.isCancelled()) {
            throw new BusinessRuleException("This change is already cancelled.");
        }
        if (!change.getEffectiveFrom().isAfter(loader.today())) {
            throw new BusinessRuleException("This change started on " + PayText.date(change.getEffectiveFrom())
                    + ", so it can't be cancelled: make a new change instead.");
        }
        Set<UUID> vacancyIds = new LinkedHashSet<>(periods.findVacancyIdsByVacancyPayChangeId(changeId));
        Map<UUID, PeriodHead> latest = planner.latestPeriods(vacancyIds);
        List<UUID> later = vacancyIds.stream()
                .filter(id -> latest.containsKey(id)
                        && latest.get(id).getEffectiveFrom().isAfter(change.getEffectiveFrom()))
                .toList();
        if (!later.isEmpty()) {
            throw new BusinessRuleException("A later change is saved for " + codes(change, later)
                    + ": cancel it first.");
        }
        int deleted = periods.deleteByVacancyPayChangeId(changeId);
        change.cancel(adminId, cleanReason, clock.instant());
        changes.save(change);
        events.publishEvent(new PayrollChangeWithdrawnEvent(ChangeSourceKind.VACANCY_PAY_CHANGE, changeId));
        log.info("Pay terms change {} cancelled: periods deleted: {} (from {})", changeId, deleted,
                change.getEffectiveFrom());
        return queries.view(changeId);
    }

    // =================================================================================================================
    // Preview and refusals
    // =================================================================================================================

    /** The preview of a plan: 2d's counts of the changing vacancies, the listed rows and the notes. */
    private PayChangePreviewView preview(Plan plan) {
        List<Row> changing = plan.changing();
        ChangeImpactView impact = changeImpact.vacancyPayChangePreview(
                changing.stream().map(Row::vacancy).toList(), plan.effectiveFrom());
        Listing listing = planner.listing(plan.rows());
        List<String> notes = List.of(PREVIEW_RECHECK, PREVIEW_WORKERS);
        return new PayChangePreviewView(plan.kind(), plan.scope(), plan.effectiveFrom(),
                plan.target() == null ? null : plan.target().view(), impact, plan.money(), changing.size(),
                plan.skipped(), plan.workers().size(), plan.skipCounts(), listing.rows(), listing.cut(), notes);
    }

    /**
     * Refuses a save that would change no vacancy (a change row always changes at least one). One vacancy: its skip, on
     * the field to fix (the date, or the version); a block gives one problem per block. A type: "Nothing to move", with
     * one problem per skip reason and its count.
     */
    private static void refuseIfNothingChanges(Plan plan) {
        if (!plan.changing().isEmpty()) {
            return;
        }
        if (plan.scope() == VacancyPayChangeScope.TYPE) {
            throw nothingToMove(plan);
        }
        if (plan.rows().isEmpty()) {
            throw new BusinessRuleException("Nothing to change: the vacancy isn't running on "
                    + PayText.date(plan.effectiveFrom()) + ".");
        }
        Row row = plan.rows().get(0);
        switch (row.skipReason()) {
            case DATE_NOT_AFTER_CURRENT, CHANGE_ALREADY_SCHEDULED ->
                    throw VacancyPayChangePlanner.refusal("effectiveFrom", row.skipText());
            case ALREADY_ON_VERSION, OTHER_STRUCTURE ->
                    throw VacancyPayChangePlanner.refusal("payStructureVersionId", row.skipText());
            case BLOCKED -> {
                List<ApiError.FieldError> problems = row.blocks().stream()
                        .map(block -> new ApiError.FieldError(null, block))
                        .toList();
                PayStructureRefusals.throwIfAny(problems,
                        n -> "The change can't be saved: " + n + " problems. Fix them and try again.");
                throw new BusinessRuleException(row.skipText());
            }
            default -> throw new BusinessRuleException(row.skipText());
        }
    }

    /** A TYPE move with no vacancy to move, with one problem per skip reason. */
    private static BusinessRuleException nothingToMove(Plan plan) {
        String type = plan.vacancyType().label();
        int version = plan.target().versionNo();
        String date = PayText.date(plan.effectiveFrom());
        int n = plan.rows().size();
        String message;
        if (n == 0) {
            message = "Nothing to move: no " + type + " vacancy is running on " + date + ".";
        } else if (n == 1) {
            message = "Nothing to move: the one running " + type + " vacancy can't move to version " + version
                    + " from " + date + ".";
        } else {
            message = "Nothing to move: none of the " + n + " running " + type + " vacancies can move to version "
                    + version + " from " + date + ".";
        }
        List<ApiError.FieldError> problems = plan.skipCounts().stream()
                .map(c -> new ApiError.FieldError(null, VacancyPayChangePlanner.count(c.count(), "vacancy",
                        "vacancies") + " " + reasonText(c.reason(), version, date) + "."))
                .toList();
        return new BusinessRuleException(message, problems);
    }

    /** A skip reason after a count of vacancies, as "Nothing to move" lists it. */
    private static String reasonText(PayChangeSkipReason reason, int version, String date) {
        return switch (reason) {
            case NOT_RUNNING -> "no longer running";
            case NO_PAY_TERMS -> "with no pay terms";
            case ALREADY_ON_VERSION -> "already on version " + version + " or a newer one";
            case OTHER_STRUCTURE -> "on another Pay Structure";
            case DATE_NOT_AFTER_CURRENT -> "with pay terms starting on or after " + date;
            case CHANGE_ALREADY_SCHEDULED -> "with a change already saved from " + date + " or later";
            case BLOCKED -> "blocked by a check on the new terms";
            case QUOTE_REFUSED -> "that can't be quoted on the new terms";
            case CHANGED_WHILE_SAVING -> "changed while saving";
        };
    }

    // =================================================================================================================
    // Request checks
    // =================================================================================================================

    /** 400 when a move's command can't be planned at all (the request's own validation normally catches these). */
    private static void checkShape(MovePayTermsCommand command) {
        Objects.requireNonNull(command, "command");
        if (command.scope() == null) {
            throw new ValidationException("Send scope: VACANCY or TYPE.");
        }
        if ((command.scope() == VacancyPayChangeScope.VACANCY) != (command.vacancyId() != null)) {
            throw new ValidationException(SCOPE_SHAPE);
        }
        if (command.payStructureVersionId() == null) {
            throw new ValidationException("Send payStructureVersionId: the version to move to.");
        }
        if (command.effectiveFrom() == null) {
            throw new ValidationException("Send effectiveFrom: the first day of the new terms.");
        }
    }

    /** 400 when a lock break's command can't be planned at all (the request's validation normally catches these). */
    private static void checkShape(BreakLockCommand command) {
        Objects.requireNonNull(command, "command");
        if (command.vacancyId() == null) {
            throw new ValidationException("Send the vacancy whose lock to break.");
        }
        if (command.effectiveFrom() == null) {
            throw new ValidationException("Send effectiveFrom: the first day of the new values.");
        }
        if (command.values().size() > MAX_BREAK_VALUES) {
            throw new ValidationException("Send at most " + MAX_BREAK_VALUES + " values in one lock break.");
        }
    }

    /**
     * A save's own checks before anything is planned, reported together: the reason (cleaned as 2d cleans it) and a
     * date not after today. Returns the cleaned reason.
     */
    private String checkSave(String reason, LocalDate effectiveFrom) {
        List<ApiError.FieldError> problems = new ArrayList<>();
        String cleanReason = cleanReason(reason, problems);
        LocalDate today = loader.today();
        if (!effectiveFrom.isAfter(today)) {
            problems.add(new ApiError.FieldError("effectiveFrom", VacancyPayChangePlanner.fromTomorrowText(today)));
        }
        PayStructureRefusals.throwIfAny(problems);
        return cleanReason;
    }

    /** The reason as saved ({@link PayText#cleanName}, as 2d saves it); a problem on {@code reason} when unusable. */
    private static String cleanReason(String reason, List<ApiError.FieldError> problems) {
        String clean = PayText.cleanName(reason);
        if (clean.isEmpty()) {
            problems.add(new ApiError.FieldError("reason", REASON_REQUIRED));
        } else if (clean.length() > VacancyPayChange.REASON_MAX_LENGTH) {
            problems.add(new ApiError.FieldError("reason", "Keep the reason to "
                    + VacancyPayChange.REASON_MAX_LENGTH + " characters or fewer."));
        }
        return clean;
    }

    /**
     * The codes of the vacancies with a later change, from the change's details (the ids when the details can't be
     * read), at most {@value #MAX_CODES_NAMED}, then how many more.
     */
    private String codes(VacancyPayChange change, List<UUID> vacancyIds) {
        Map<UUID, String> codeById = new HashMap<>();
        try {
            VacancyPayChangeDetails details = objectMapper.readValue(change.getDetails(),
                    VacancyPayChangeDetails.class);
            if (details != null) {
                details.changed().forEach(c -> codeById.put(c.vacancyId(), c.vacancyCode()));
            }
        } catch (JacksonException e) {
            log.warn("The details of pay terms change {} can't be read; naming vacancies by id", change.getId(), e);
        }
        List<String> names = vacancyIds.stream()
                .map(id -> codeById.get(id) != null ? codeById.get(id) : id.toString())
                .sorted(Comparator.naturalOrder())
                .toList();
        String shown = String.join(", ", names.subList(0, Math.min(names.size(), MAX_CODES_NAMED)));
        return names.size() > MAX_CODES_NAMED ? shown + " and " + (names.size() - MAX_CODES_NAMED) + " more" : shown;
    }
}
