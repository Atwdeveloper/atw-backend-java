package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeSavedEvent;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangePlanner.Listing;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangePlanner.Plan;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangePlanner.Row;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChange;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeWorker;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeWorkerRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValue;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValueRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository.PeriodHead;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Saves a planned pay terms change (payroll redesign step 2e, V89): one change row, one new pay terms period per
 * changed vacancy with its complete values and its quote, the workers to tell, and the event that emails the companies.
 *
 * <p><b>All or nothing, inside the caller's transaction</b> ({@code MANDATORY}: {@link VacancyPayChangeService}'s save,
 * which planned the change in the same transaction). A per-vacancy problem was already a skip in the plan; any error
 * here rolls back everything, the change row, every period and the event included.</p>
 *
 * <p><b>Serialised.</b> It first takes the one advisory lock every step 2e save and cancel takes
 * ({@link VacancyPayChangeRepository#lockChanges}), then checks the date again (the day may have turned since the plan)
 * and re-reads each changing vacancy's latest period: one that is no longer the period the plan followed was changed
 * by a save or a cancel that committed meanwhile, so its plan is stale. For one vacancy that is a 409 (preview again);
 * a TYPE move skips that vacancy instead ({@code CHANGED_WHILE_SAVING}), and is a 409 only when none is left. Under the
 * lock, nothing else can add or remove a period of these vacancies until this transaction ends.</p>
 *
 * <p><b>Why the values are copied from the quote.</b> Each period holds the complete values in force (every component
 * with a value, chosen or not), exactly as publish saves them ({@code VacancyPayTermsServiceImpl.lockAtPublish}), so
 * payroll reads one period and never falls back to version defaults. The quote's {@code valuesUsed} is that list.</p>
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class VacancyPayChangeWriter {

    /** The 409 of a one-vacancy change whose latest period changed while saving. */
    static final String ONE_CHANGED_WHILE_SAVING =
            "The vacancy's pay terms changed while you were saving. Preview again.";

    /** The 409 of a TYPE move whose every vacancy's latest period changed while saving. */
    static final String EVERY_CHANGED_WHILE_SAVING =
            "Every vacancy's pay terms changed while you were saving. Preview again.";

    private static final Logger log = LoggerFactory.getLogger(VacancyPayChangeWriter.class);

    private final VacancyPayChangePlanner planner;
    private final PayStructureLoader loader;
    private final VacancyPayChangeRepository changes;
    private final VacancyPayChangeWorkerRepository changeWorkers;
    private final VacancyPayStructureRepository periods;
    private final VacancyPayComponentValueRepository periodValues;
    private final ApplicationEventPublisher events;
    private final ObjectMapper objectMapper;
    /** How many days before its date a change's companies are reminded (the change notices' own setting, step 2d). */
    private final int reminderDaysBefore;
    /** Whether change notices are on (2d's switch): off, no company is told about the change, now or later. */
    private final boolean changeNoticesEnabled;

    VacancyPayChangeWriter(VacancyPayChangePlanner planner, PayStructureLoader loader,
                           VacancyPayChangeRepository changes, VacancyPayChangeWorkerRepository changeWorkers,
                           VacancyPayStructureRepository periods, VacancyPayComponentValueRepository periodValues,
                           ApplicationEventPublisher events, ObjectMapper objectMapper,
                           @Value("${atw.payroll.change-notices.reminder-days-before:3}") int reminderDaysBefore,
                           @Value("${atw.payroll.change-notices.enabled:true}") boolean changeNoticesEnabled) {
        this.planner = planner;
        this.loader = loader;
        this.changes = changes;
        this.changeWorkers = changeWorkers;
        this.periods = periods;
        this.periodValues = periodValues;
        this.events = events;
        this.objectMapper = objectMapper;
        this.reminderDaysBefore = reminderDaysBefore;
        this.changeNoticesEnabled = changeNoticesEnabled;
    }

    /**
     * Saves the plan (see the class Javadoc) and publishes {@link PayrollChangeSavedEvent} in this transaction, so the
     * change notices email the companies once it commits.
     *
     * @param plan    the plan, worked out in this transaction, with at least one changing vacancy
     * @param adminId the Super Admin saving it
     * @param reason  the reason, already cleaned and checked
     * @throws BusinessRuleException (422) when the date is no longer after today
     * @throws ConflictException     (409) when the plan is stale (see the class Javadoc)
     */
    public PayChangeResultView write(Plan plan, UUID adminId, String reason) {
        Objects.requireNonNull(plan, "plan");
        changes.lockChanges();
        LocalDate today = loader.today();
        if (!plan.effectiveFrom().isAfter(today)) {
            String message = "It is now " + PayText.date(today) + ": pick a date from tomorrow ("
                    + PayText.date(today.plusDays(1)) + ") or later.";
            throw new BusinessRuleException(message, List.of(new ApiError.FieldError("effectiveFrom", message)));
        }
        Plan checked = recheck(plan);
        List<Row> changing = checked.changing();
        Set<UUID> workers = checked.workers();
        VacancyPayChange change = changes.save(VacancyPayChange.saved(checked.kind(), checked.scope(),
                checked.vacancyType(), checked.vacancyId(),
                checked.target() == null ? null : checked.target().versionId(), checked.effectiveFrom(), reason,
                adminId, changing.size(), checked.skipped(), workers.size(), json(details(checked))));
        for (Row row : changing) {
            RunningVacancy vacancy = row.vacancy();
            VacancyPayStructure period = periods.save(VacancyPayStructure.changed(vacancy.vacancyId(),
                    row.toVersionId(), checked.effectiveFrom(), checked.kind(), reason, adminId, json(row.after()),
                    change.getId()));
            periodValues.saveAll(row.after().valuesUsed().stream()
                    .map(v -> new VacancyPayComponentValue(period.getId(), v.componentId(), v.value(),
                            v.startsAfterHours()))
                    .toList());
            changeWorkers.saveAll(vacancy.activeWorkerIds().stream()
                    .map(workerId -> new VacancyPayChangeWorker(change.getId(), vacancy.vacancyId(), workerId))
                    .toList());
        }
        events.publishEvent(new PayrollChangeSavedEvent(ChangeSourceKind.VACANCY_PAY_CHANGE, change.getId()));
        log.info("Pay terms change {} saved: {} {} from {}; vacancies changed: {}, skipped: {}; workers to tell: {}",
                change.getId(), checked.kind(), checked.scope(), checked.effectiveFrom(), changing.size(),
                checked.skipped(), workers.size());

        Listing listing = planner.listing(checked.rows());
        return new PayChangeResultView(change.getId(), checked.kind(), checked.scope(), checked.effectiveFrom(),
                changing.size(), checked.skipped(), checked.skipCounts(), listing.rows(), listing.cut(),
                checked.companies().size(), workers.size(), notes(changeNoticesEnabled, reminderDaysBefore,
                checked.effectiveFrom(), today, workers.size()));
    }

    /**
     * The plan with each changing vacancy's latest period read again under the lock: unchanged when every one is
     * still the period the plan followed.
     */
    private Plan recheck(Plan plan) {
        List<Row> changing = plan.changing();
        Map<UUID, PeriodHead> latest = planner.latestPeriods(changing.stream().map(r -> r.vacancy().vacancyId())
                .toList());
        boolean stale = false;
        List<Row> rows = new ArrayList<>(plan.rows().size());
        for (Row row : plan.rows()) {
            if (row.changes()) {
                PeriodHead head = latest.get(row.vacancy().vacancyId());
                if (head == null || !head.getId().equals(row.basisPeriodId())) {
                    if (plan.scope() == VacancyPayChangeScope.VACANCY) {
                        throw new ConflictException(ONE_CHANGED_WHILE_SAVING);
                    }
                    log.info("Pay terms move: vacancy {} skipped, its pay terms changed while saving",
                            row.vacancy().vacancyCode());
                    rows.add(row.skippedWhileSaving());
                    stale = true;
                    continue;
                }
            }
            rows.add(row);
        }
        Plan checked = stale ? plan.withRows(rows) : plan;
        if (checked.changing().isEmpty()) {
            throw new ConflictException(EVERY_CHANGED_WHILE_SAVING);
        }
        return checked;
    }

    /** The change's details: every changed and skipped vacancy, by code (no period ids: a cancel deletes them). */
    private static VacancyPayChangeDetails details(Plan plan) {
        List<VacancyPayChangeDetails.Changed> changed = new ArrayList<>();
        List<VacancyPayChangeDetails.Skipped> skipped = new ArrayList<>();
        for (Row row : plan.rows()) {
            RunningVacancy vacancy = row.vacancy();
            if (row.changes()) {
                changed.add(new VacancyPayChangeDetails.Changed(vacancy.vacancyId(), vacancy.vacancyCode(),
                        vacancy.companyId(), row.fromVersionId(), row.fromVersionNo(), row.toVersionId(),
                        row.toVersionNo(), vacancy.activeWorkerIds().size(), row.valueChanges(), row.warnings()));
            } else {
                skipped.add(new VacancyPayChangeDetails.Skipped(vacancy.vacancyId(), vacancy.vacancyCode(),
                        vacancy.companyId(), row.skipReason(), row.skipText()));
            }
        }
        return new VacancyPayChangeDetails(changed, skipped);
    }

    /**
     * Who is told and how: the companies by 2d's change notices (an email now, and a reminder a few days before the
     * date unless the date is already inside that window, as {@code ChangeNoticeService} decides; nothing while the
     * notices are switched off), the workers not yet.
     */
    static List<String> notes(boolean changeNoticesEnabled, int reminderDaysBefore, LocalDate effectiveFrom,
                              LocalDate today, int workers) {
        String days = VacancyPayChangePlanner.count(reminderDaysBefore, "day", "days");
        String companies = !changeNoticesEnabled
                ? "Company owners aren't emailed: change notices are switched off."
                : effectiveFrom.isAfter(today.plusDays(reminderDaysBefore))
                ? "Company owners are emailed about the change and reminded " + days + " before "
                        + PayText.date(effectiveFrom) + "."
                : "Company owners are emailed about the change. It starts within " + days + ", so no reminder"
                        + " follows.";
        return List.of(companies, "Workers aren't messaged yet: "
                + VacancyPayChangePlanner.count(workers, "worker is", "workers are") + " recorded to tell.");
    }

    private String json(Object value) {
        return objectMapper.writeValueAsString(value);
    }
}
