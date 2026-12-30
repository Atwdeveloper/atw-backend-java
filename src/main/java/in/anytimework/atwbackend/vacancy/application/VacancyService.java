package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.vacancy.application.lookup.ShiftCalendar;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyDaysAddedEvent;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyPayChoice;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistory;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistoryRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Vacancy lifecycle: create (as {@code DRAFT}), get, list, update (the full field-locking + directional
 * rule enforcement - see below), publish ({@code DRAFT -> PUBLISHED}, the fail-closed cost/compliance
 * gate), a live cost-preview read, status history, and delete (DRAFT only - a published vacancy is never
 * deleted, only cancelled, which is Phase 2). Authorization ({@code vacancy.view/create/edit/delete/publish})
 * is left entirely to the admin controller (a later stage, not built this round), mirroring
 * {@code CompanyService}'s own precedent of never checking permissions in the service layer.
 *
 * <p><strong>Field locking is the single most important behavior in this class</strong> (see
 * {@link Vacancy}'s class Javadoc for the authoritative tier definitions - this class enforces exactly
 * those tiers and nothing more). {@link #update} always re-validates every tier against a FRESH,
 * pessimistically-locked row (via {@link VacancyRepository#findByIdForUpdate}), never a possibly-stale
 * one, so two concurrent updates - or an update racing a {@link #publish} - can never both validate
 * against the same snapshot. A locked field whose submitted value equals its current persisted value
 * always succeeds as a no-op; only an ACTUAL change to a locked field is rejected. The same pessimistic
 * lock is used by {@link #publish} (racing an update) and, as a deliberate strengthening beyond what was
 * strictly specified, by {@link #delete} too - without it, a concurrent publish could flip a vacancy to
 * {@code PUBLISHED} in the instant between this class checking "is it DRAFT?" and issuing the DELETE,
 * which would hard-delete a vacancy that must never be deleted once published.</p>
 *
 * <p><strong>{@link #publish} is a fail-closed gate, by design.</strong> Every check throws
 * {@link BusinessRuleException} the instant something is missing or violated - nothing is ever silently skipped or
 * defaulted. Since payroll redesign step 1e the pay checks are payroll's: {@link VacancyPayTermsService#lockAtPublish}
 * quotes the vacancy with the same engine Try it and payroll use (minimum wage after the Benefits inside the pay rate,
 * the Bonus and Salary EL legal minimums, the designation's statutory switches) and, when nothing blocks, locks the Pay
 * Structure version, the complete values and the quote in payroll's own tables, inside this transaction. This class
 * keeps only the vacancy's own checks: DRAFT, night-shift transport safety, the trial (the cap in force that day, then
 * fitting inside the working days a worker can still join for) and the designation's gross-pay cap.</p>
 *
 * <p><strong>Per-type rules (payroll redesign step 1g, plan §18 AJ-2, AJ-5, AJ-6).</strong> The payout frequency is
 * never chosen: it is copied from the type's rule ({@link VacancyTypeRuleService}) on every save while DRAFT. A Salary
 * trial is in days and every other type's in hours; the other unit is refused, and the trial locks at publish. A
 * vacancy may allow overtime only when its type's Pay Structure offers an active Overtime Pay (checked by payroll on
 * save and at publish).</p>
 *
 * <p><strong>Cross-module reads only, never a direct repository/entity reference</strong> - this class
 * depends on {@link CompanyLookupService}/{@link DesignationLookupService}/{@link PayrollSettingLookup}/
 * {@link VacancyPayTermsService}, the sanctioned {@code @NamedInterface} boundary of each owning module, exactly as
 * {@code CompanyService} itself depends on {@code IndustryLookupService}/{@code GeographyLookupService}.</p>
 */
@Service
public class VacancyService {

    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);
    private static final String TIER1_REASON = "cannot be changed once a vacancy is published";
    private static final String TIER2_REASON = "cannot be changed once a vacancy is published and a worker has already joined (firstApplicantAt is set)";

    /** Real, directly queryable scalar columns only - see {@code SortValidation}'s Javadoc for why. */
    private static final Set<String> ALLOWED_SORT = Set.of(
            "vacancyCode", "status", "vacancyType", "payRate", "startDate", "endDate", "createdAt");

    private final VacancyRepository vacancies;
    private final VacancyStatusHistoryRepository statusHistory;
    private final VacancyApplicationRepository applications;
    private final CompanyLookupService companyLookup;
    private final DesignationLookupService designationLookup;
    private final PayrollSettingLookup payrollSettingLookup;
    private final VacancyPayTermsService payTerms;
    private final VacancyTypeRuleService typeRules;
    private final AdminActorLookupService adminActorLookup;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final VacancyAssignmentEndingService assignmentEndingService;
    private final CurrentAdmin currentAdmin;
    /** Announces an end date moved later on a published vacancy (step 2h, BB-9: Earned Leave drawn again). */
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public VacancyService(VacancyRepository vacancies, VacancyStatusHistoryRepository statusHistory,
                          VacancyApplicationRepository applications, CompanyLookupService companyLookup,
                          DesignationLookupService designationLookup, PayrollSettingLookup payrollSettingLookup,
                          VacancyPayTermsService payTerms, VacancyTypeRuleService typeRules,
                          AdminActorLookupService adminActorLookup, VacancyAssignmentLookupService assignmentLookup,
                          VacancyAssignmentEndingService assignmentEndingService, CurrentAdmin currentAdmin,
                          ApplicationEventPublisher events, Clock clock) {
        this.vacancies = vacancies;
        this.statusHistory = statusHistory;
        this.applications = applications;
        this.companyLookup = companyLookup;
        this.designationLookup = designationLookup;
        this.payrollSettingLookup = payrollSettingLookup;
        this.payTerms = payTerms;
        this.typeRules = typeRules;
        this.adminActorLookup = adminActorLookup;
        this.assignmentLookup = assignmentLookup;
        this.assignmentEndingService = assignmentEndingService;
        this.currentAdmin = currentAdmin;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public VacancyView get(UUID id) {
        Vacancy vacancy = findOrThrow(id);
        return toView(vacancy);
    }

    @Transactional(readOnly = true)
    public PageResponse<VacancyView> list(VacancySearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<Vacancy>> predicates = buildPredicates(criteria);
        Page<Vacancy> page = vacancies.findAll(Specifications.allOf(predicates), pageable);
        Map<UUID, String> companyNames = resolveCompanyNames(page.getContent().stream().map(Vacancy::getCompanyId).toList());
        Map<UUID, String> designationNames = resolveDesignationNames(page.getContent().stream().map(Vacancy::getDesignationId).toList());
        return PageResponse.from(page.map(v -> toView(v, companyNames, designationNames)));
    }

    private List<Specification<Vacancy>> buildPredicates(VacancySearchCriteria criteria) {
        List<Specification<Vacancy>> predicates = new ArrayList<>();
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(VacancySpecifications.hasStatus(criteria.statuses()));
        }
        if (criteria.vacancyTypes() != null && !criteria.vacancyTypes().isEmpty()) {
            predicates.add(VacancySpecifications.hasVacancyType(criteria.vacancyTypes()));
        }
        if (criteria.companyId() != null) {
            predicates.add(VacancySpecifications.hasCompanyId(criteria.companyId()));
        }
        if (criteria.designationIds() != null && !criteria.designationIds().isEmpty()) {
            predicates.add(VacancySpecifications.hasDesignationId(criteria.designationIds()));
        }
        if (StringUtils.hasText(criteria.search())) {
            predicates.add(VacancySpecifications.matchesSearch(criteria.search()));
        }
        return predicates;
    }

    /**
     * Creates a new {@code DRAFT} vacancy. Deliberately lighter validation than {@link #update} - see
     * {@link CreateVacancyCommand}'s class Javadoc for the full reasoning:
     * <ul>
     *   <li>{@code companyId} must exist and currently be {@code ACTIVE} ({@link CompanyLookupService#isActive}) -
     *       otherwise {@link ValidationException}.</li>
     *   <li>{@code companyAddressId} must belong to {@code companyId}
     *       ({@link CompanyLookupService#addressBelongsToCompany}) - otherwise {@link ValidationException}.</li>
     *   <li>{@code designationId} must exist ({@link DesignationLookupService#exists}) - otherwise
     *       {@link ValidationException}.</li>
     *   <li>{@code weekOffDays} format is validated (every entry must be a real {@link DayOfWeek} constant
     *       name) - see {@link Vacancy}'s class Javadoc: "validated as such at the service layer".</li>
     *   <li>{@code payValues} must be company choices of the type's Pay Structure version in force today, inside
     *       their limits, and {@code overtimeAllowed} needs an active Overtime Pay there
     *       ({@link VacancyPayTermsService#checkDraftPayTerms}, a 422 per problem).</li>
     *   <li>The trial ({@link #validateTrial}): a Salary trial in days, any other type's in hours, the other unit
     *       refused (400), each within its Payroll Settings cap (422).</li>
     * </ul>
     * The payout frequency comes from the type's rule ({@link VacancyTypeRuleService#payoutFrequency}).
     * Deliberately does NOT re-check {@code headcountRequired > 0}/{@code payRate > 0}/
     * {@code endDate >= startDate} (Bean Validation on the request DTO, not this service - see
     * {@link CreateVacancyCommand}) and does NOT check the minimum wage or the legal minimums - those are
     * {@link #publish}-only, by design, so an admin can start drafting a vacancy before every rate is configured.
     *
     * <p>{@code vacancyCode} is server-generated via a dedicated Postgres sequence
     * ({@link VacancyRepository#nextVacancyCodeSequenceValue()}), mirroring
     * {@code CompanyService.generateCompanyCode}'s exact mechanism and format
     * ("VAC" + 7-digit zero-padded sequence value). An initial {@link VacancyStatusHistory} row
     * ({@code null -> DRAFT}) is written, mirroring {@code CompanyService.create}'s identical precedent.</p>
     */
    @Transactional
    public VacancyView create(CreateVacancyCommand command) {
        if (!companyLookup.isActive(command.companyId())) {
            throw new ValidationException("Unknown or inactive company.");
        }
        if (!companyLookup.addressBelongsToCompany(command.companyId(), command.companyAddressId())) {
            throw new ValidationException("The company address does not belong to this company.");
        }
        if (!designationLookup.exists(command.designationId())) {
            throw new ValidationException("Unknown designation.");
        }
        List<String> weekOffDays = command.weekOffDays() == null ? List.of() : command.weekOffDays();
        validateWeekOffDays(weekOffDays);
        validateTrial(command.vacancyType(), command.trialPeriodDays(), command.trialPeriodHours(), LocalDate.now(clock));
        payTerms.checkDraftPayTerms(payType(command.vacancyType()), command.payValues(), command.overtimeAllowed());

        Vacancy vacancy = new Vacancy(generateVacancyCode(), command.companyId(), command.companyAddressId(),
                command.designationId(), command.vacancyType(), command.headcountRequired(), command.payRate(),
                command.startDate(), command.endDate(), command.shiftStartTime(), command.shiftEndTime(),
                command.lunchDurationMinutes(), command.lunchPaid(), command.foodProvided(),
                weekOffDays.toArray(new String[0]), command.overtimeAllowed(), typeRules.payoutFrequency(command.vacancyType()),
                toChoices(command.payValues()), command.transportSafetyConfirmed(), command.trialPeriodDays(),
                command.trialPeriodHours(), command.trialPeriodPaid(), command.autoRefillEnabled(),
                command.minimumRating());
        vacancy = vacancies.save(vacancy);
        statusHistory.save(new VacancyStatusHistory(vacancy.getId(), null, VacancyStatus.DRAFT, null,
                currentAdmin.id().orElse(null), currentAdmin.email().orElse(null)));
        return toView(vacancy);
    }

    /**
     * Enforces every field-locking tier and directional constraint described on {@link Vacancy}'s class
     * Javadoc - re-read it before changing anything here. Re-validates against a FRESH,
     * pessimistically-locked row ({@link VacancyRepository#findByIdForUpdate}), never the possibly-stale
     * instance a caller might otherwise be holding, so a concurrent update/publish can never be missed.
     *
     * <p>{@code command} represents the FULL desired new state (every field always present - not a
     * partial PATCH). For every Tier 1/Tier 2 field, a submitted value equal to the current persisted
     * value always succeeds as a no-op; only an actual change to a locked field throws
     * {@link BusinessRuleException}. {@code payRate}/{@code headcountRequired}/{@code endDate} are
     * directionally constrained (increase/increase/extend-only) once published, freely bidirectional
     * while {@code DRAFT}; {@code headcountRequired} additionally can never be set below
     * {@code headcountFilled}, in every status (always 0 in Phase 1 - see {@link Vacancy}'s class
     * Javadoc - so this never actually trips today, but is correct and ready for Phase 2).</p>
     *
     * <p>Deliberately does NOT re-validate that {@code designationId}/{@code companyAddressId} still
     * exist/belong to the company when changed while {@code DRAFT} (unlike {@link #create}) - the
     * composite database foreign key ({@code fk_vacancy_company_address}, see {@code V45__vacancy.sql})
     * already makes it structurally impossible to persist a mismatched pair, so this is a UX-polish
     * trade-off (a DB constraint violation instead of a friendly 400) rather than a data-integrity gap;
     * see this implementation's final report for the explicit call-out.</p>
     *
     * <p><strong>From this phase: a genuine {@code endDate} EXTENSION also runs
     * {@link #resolveExtensionConflicts}</strong> - see that private method's own Javadoc for the full
     * "a worker whose extended days overlap another booking keeps his old end date" rule.</p>
     *
     * <p><strong>Payroll redesign step 1f: an {@code endDate} moved later also reopens payroll</strong> on the
     * vacancy's running assignments ({@link #reopenPayrollOfRunningAssignments}), so the added days get credited.</p>
     *
     * <p><strong>Step 1g:</strong> while DRAFT the trial, the pay values and "overtime allowed" are checked exactly as
     * on {@link #create}, and the payout frequency follows the (possibly changed) type's rule. Once published the trial
     * is Tier 1 like the other pay terms, so it is no longer re-checked against its cap (a cap lowered later must not
     * block editing the vacancy's other fields), and the payout frequency stays as it was at publish. But the start
     * date stays open until the first worker joins (Tier 2), and a later start leaves fewer days for the trial, which
     * can no longer shrink: a start moved past both the old start and today must still leave the trial room to be
     * passed ({@link #checkTrialFits}, plan §18 AJ-6), or the update is refused before anything changes.</p>
     */
    @Transactional
    public VacancyView update(UUID id, UpdateVacancyCommand command) {
        Vacancy vacancy = findForUpdateOrThrow(id);
        if (vacancy.getStatus() == VacancyStatus.CANCELLED || vacancy.getStatus() == VacancyStatus.COMPLETED) {
            // Step 2h (plan §18 BB-9): a cancelled vacancy is never edited or reopened; the company gets a new one.
            throw new BusinessRuleException("A " + vacancy.getStatus() + " vacancy can't be edited. Create a new "
                    + "vacancy instead.");
        }
        LocalDate today = LocalDate.now(clock);
        boolean tier1Locked = vacancy.getStatus() != VacancyStatus.DRAFT;
        boolean tier2Locked = tier1Locked && vacancy.getFirstApplicantAt() != null;

        List<String> weekOffDays = command.weekOffDays() == null ? List.of() : command.weekOffDays();
        validateWeekOffDays(weekOffDays);

        if (tier1Locked) {
            rejectIfChanged("vacancyType", vacancy.getVacancyType(), command.vacancyType(), TIER1_REASON);
            rejectIfChanged("designationId", vacancy.getDesignationId(), command.designationId(), TIER1_REASON);
            rejectIfChanged("companyAddressId", vacancy.getCompanyAddressId(), command.companyAddressId(), TIER1_REASON);
            rejectIfChanged("shiftStartTime", vacancy.getShiftStartTime(), command.shiftStartTime(), TIER1_REASON);
            rejectIfChanged("shiftEndTime", vacancy.getShiftEndTime(), command.shiftEndTime(), TIER1_REASON);
            rejectIfChanged("lunchDurationMinutes", vacancy.getLunchDurationMinutes(), command.lunchDurationMinutes(), TIER1_REASON);
            rejectIfChanged("lunchPaid", vacancy.isLunchPaid(), command.lunchPaid(), TIER1_REASON);
            rejectIfChanged("foodProvided", vacancy.isFoodProvided(), command.foodProvided(), TIER1_REASON);
            rejectIfWeekOffDaysChanged(vacancy.getWeekOffDays(), weekOffDays);
            rejectIfChanged("overtimeAllowed", vacancy.isOvertimeAllowed(), command.overtimeAllowed(), TIER1_REASON);
            rejectIfChanged("payValues", vacancy.getPayValues(), Set.copyOf(toChoices(command.payValues())), TIER1_REASON);
            rejectIfChanged("transportSafetyConfirmed", vacancy.isTransportSafetyConfirmed(), command.transportSafetyConfirmed(), TIER1_REASON);
            rejectIfChanged("trialPeriodDays", vacancy.getTrialPeriodDays(), command.trialPeriodDays(), TIER1_REASON);
            rejectIfChanged("trialPeriodHours", vacancy.getTrialPeriodHours(), command.trialPeriodHours(), TIER1_REASON);
            rejectIfChanged("trialPeriodPaid", vacancy.isTrialPeriodPaid(), command.trialPeriodPaid(), TIER1_REASON);
        } else {
            validateTrial(command.vacancyType(), command.trialPeriodDays(), command.trialPeriodHours(), today);
            payTerms.checkDraftPayTerms(payType(command.vacancyType()), command.payValues(), command.overtimeAllowed());
        }

        if (tier2Locked) {
            rejectIfChanged("startDate", vacancy.getStartDate(), command.startDate(), TIER2_REASON);
            rejectIfChanged("autoRefillEnabled", vacancy.isAutoRefillEnabled(), command.autoRefillEnabled(), TIER2_REASON);
            rejectIfBigDecimalChanged("minimumRating", vacancy.getMinimumRating(), command.minimumRating(), TIER2_REASON);
        }

        if (tier1Locked) {
            if (command.payRate().compareTo(vacancy.getPayRate()) < 0) {
                throw new BusinessRuleException("'payRate' can only be increased once a vacancy is published (current: "
                        + vacancy.getPayRate() + ", requested: " + command.payRate() + ").");
            }
            if (command.headcountRequired() < vacancy.getHeadcountRequired()) {
                throw new BusinessRuleException("'headcountRequired' can only be increased once a vacancy is published (current: "
                        + vacancy.getHeadcountRequired() + ", requested: " + command.headcountRequired() + ").");
            }
            if (command.endDate().isBefore(vacancy.getEndDate())) {
                throw new BusinessRuleException("'endDate' can only be extended once a vacancy is published, never moved "
                        + "earlier (current: " + vacancy.getEndDate() + ", requested: " + command.endDate() + "). "
                        + "To end it earlier, shorten it (POST /api/v1/admin/vacancies/{id}/cancellation/preview).");
            }
        }
        // Absolute floor, in every status (not only once published) - headcountFilled represents
        // workers genuinely already placed into the role. Always 0 in Phase 1 (no mutator exists yet -
        // see Vacancy's class Javadoc), so this never actually trips today, but is correct and ready for
        // Phase 2's direct-assign logic.
        if (command.headcountRequired() < vacancy.getHeadcountFilled()) {
            throw new BusinessRuleException("'headcountRequired' cannot be set below the number of workers already "
                    + "filled (" + vacancy.getHeadcountFilled() + ").");
        }
        // AJ-6 once published (see this method's Javadoc): only a later start removes days a worker could still
        // work - days before today never counted. The trial and shift are Tier 1, so the vacancy's own are the
        // command's; the dates are the command's (the end date may be extended in the same request).
        if (tier1Locked && command.startDate().isAfter(latest(vacancy.getStartDate(), today))) {
            checkTrialFits(vacancy, command.startDate(), command.endDate(), paidMinutesPerShift(vacancy),
                    "Choose an earlier start date or extend the end date (the trial can't change once published).");
        }

        LocalDate previousEndDate = vacancy.getEndDate();

        vacancy.updateRoleAndLocation(command.designationId(), command.companyAddressId(), command.vacancyType());
        vacancy.updateShiftAndAmenities(command.shiftStartTime(), command.shiftEndTime(), command.lunchDurationMinutes(),
                command.lunchPaid(), command.foodProvided(), weekOffDays.toArray(new String[0]));
        // Tier 1 once published: the payout frequency stays as it was at publish, even if the rule changed since.
        vacancy.updatePayTerms(command.overtimeAllowed(), tier1Locked ? vacancy.getPayoutFrequency()
                : typeRules.payoutFrequency(command.vacancyType()), toChoices(command.payValues()));
        vacancy.confirmTransportSafety(command.transportSafetyConfirmed());
        vacancy.updateTrial(command.trialPeriodDays(), command.trialPeriodHours(), command.trialPeriodPaid());
        vacancy.updateEngagementTerms(command.startDate(), command.autoRefillEnabled(), command.minimumRating());
        vacancy.updatePayRate(command.payRate());
        vacancy.updateHeadcountRequired(command.headcountRequired());
        vacancy.updateEndDate(command.endDate());

        // Extend-only once PUBLISHED (the precondition above already rejects any decrease), so reaching
        // here with an actual date change always means a genuine EXTENSION - see this method's own Javadoc
        // and resolveExtensionConflicts's.
        if (tier1Locked && command.endDate().isAfter(previousEndDate)) {
            resolveExtensionConflicts(vacancy, previousEndDate, command.endDate());
        }
        // Deliberately AFTER the conflict endings above - see reopenPayrollOfRunningAssignments.
        if (command.endDate().isAfter(previousEndDate)) {
            reopenPayrollOfRunningAssignments(vacancy);
        }
        if (tier1Locked && command.endDate().isAfter(previousEndDate)) {
            // Step 2h (BB-9): leave days an earlier cancel or shorten removed draw Earned Leave again once back.
            events.publishEvent(new VacancyDaysAddedEvent(id, previousEndDate.plusDays(1),
                    command.endDate(), clock.instant()));
        }

        vacancies.save(vacancy);
        return toView(vacancy);
    }

    /**
     * Payroll redesign step 1f: an end date moved LATER gives the vacancy's running assignments new days to be paid
     * for, so this clears their "payroll settled" marker ({@code vacancy_application.payroll_settled_at}) and the
     * payroll credit sweep visits them again and credits the added days. The sweep sets that marker once a FINISHED
     * assignment (for a running one: its vacancy's end date had passed) has every day credited, and never comes back
     * to a settled assignment - without this clear the added days would never be paid.
     *
     * <p>Only ACCEPTED assignments that have NOT ended are reopened: an ended assignment's last day does not move
     * with the vacancy. That includes a worker this same update has just ended for
     * {@link AssignmentEndedReason#EXTENSION_CONFLICT} (the worker keeps the old end date), which is why this runs after
     * {@link #resolveExtensionConflicts}: the repository flushes those endings first, so the UPDATE skips them.
     * Credits already made are untouched - a forfeited unpaid-trial credit stays forfeited; the sweep only adds the
     * days that are still missing. One UPDATE for the whole vacancy
     * ({@link VacancyApplicationRepository#clearPayrollSettledOfRunningAssignments}); it runs under the vacancy row
     * lock this method already holds, which the sweep's {@code markPayrollSettled} also takes, so a settle can never
     * slip in between this clear and its commit.</p>
     */
    private void reopenPayrollOfRunningAssignments(Vacancy vacancy) {
        applications.clearPayrollSettledOfRunningAssignments(vacancy.getId(), VacancyApplicationStatus.ACCEPTED,
                clock.instant());
    }

    /**
     * The spec's one extra end-date-extension rule: "a worker whose extended days overlap another
     * booking keeps his old end date; his slot refills after it." Lives here, inside {@link #update}
     * itself, rather than as a separate public method - the overlap check only ever makes sense as part
     * of processing an end-date extension, it needs the OLD and NEW end dates {@link #update} already has
     * in hand, and it runs under the exact same pessimistically-locked {@code vacancy} row {@link #update}
     * already holds for the rest of the transaction (re-acquiring that same lock from inside
     * {@link VacancyAssignmentEndingService#endAssignment} below is safe - Postgres lets a transaction
     * re-request a row lock it already holds; it is never a self-deadlock).
     *
     * <p>For every worker CURRENTLY actively assigned to this vacancy, resolves their OTHER
     * currently-active assignments (if any, on a different vacancy) via {@link VacancyAssignmentLookupService}
     * and checks whether any of them overlaps the newly-ADDED period only (from the day after the OLD end
     * date through the NEW end date - the days already covered before this extension were never in
     * question). "Overlaps" is judged against that other assignment's own effective working window -
     * its day 1 ({@link VacancyAssignmentSummary#firstEmployedDay}, plan §18 AO-Q4: a worker accepted before that
     * vacancy starts is not booked before it starts, and one accepted after that day's shift ended starts the next day)
     * through {@link VacancyAssignmentSummary#vacancyEndDate()}; an assignment whose day 1 falls after its vacancy's end
     * date books no day at all, so it never conflicts - since {@code VacancyAssignmentSummary} deliberately carries no
     * separate "worker-specific end date" concept (a worker's own participation is governed by the vacancy's shared
     * {@code endDate}, exactly like this very rule).
     *
     * <p>On a genuine overlap: ends that worker's assignment HERE AND NOW via
     * {@link VacancyAssignmentEndingService#endAssignment} (reason {@link AssignmentEndedReason#EXTENSION_CONFLICT} -
     * see that enum's own Javadoc for why this is a new, more specific reason rather than
     * {@code VACANCY_ENDED}), which also raises an auto-refill signal if eligible (same entry point the
     * attendance module's own system-driven endings use - see {@code VacancyAssignmentLookupServiceImpl}).
     * This codebase has no mechanism for a FUTURE-dated/deferred assignment ending (every ending here is
     * recorded at the instant it is decided - see {@link AssignmentEndedReason#EXTENSION_CONFLICT}'s own
     * Javadoc), so "keeps his old end date" is realized as "the worker's assignment ends now, with the vacancy's own
     * (already-extended) {@code endDate} giving the auto-refill signal a full runway to work with" rather
     * than literally continuing the worker on paper until the old date then stopping - a deliberate, documented
     * interpretation given what this codebase can actually express, not an oversight.</p>
     */
    private void resolveExtensionConflicts(Vacancy vacancy, LocalDate previousEndDate, LocalDate newEndDate) {
        LocalDate extendedPeriodStart = previousEndDate.plusDays(1);
        List<VacancyApplication> activeOnThisVacancy = applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(
                vacancy.getId(), VacancyApplicationStatus.ACCEPTED);
        for (VacancyApplication application : activeOnThisVacancy) {
            if (hasConflictingBookingElsewhere(application.getWorkerId(), vacancy.getId(), extendedPeriodStart, newEndDate)) {
                assignmentEndingService.endAssignment(vacancy.getId(), application.getWorkerId(), AssignmentEndedReason.EXTENSION_CONFLICT);
            }
        }
    }

    private boolean hasConflictingBookingElsewhere(UUID workerId, UUID thisVacancyId, LocalDate windowStart, LocalDate windowEnd) {
        List<UUID> otherApplicationIds = assignmentLookup.applicationIdsForWorker(workerId);
        if (otherApplicationIds.isEmpty()) {
            return false;
        }
        Map<UUID, VacancyAssignmentSummary> summaries = assignmentLookup.getAll(otherApplicationIds);
        for (VacancyAssignmentSummary summary : summaries.values()) {
            if (!summary.active() || summary.vacancyId().equals(thisVacancyId)) {
                continue;
            }
            LocalDate otherAssignmentStart = summary.firstEmployedDay(clock.getZone());
            LocalDate otherAssignmentEnd = summary.vacancyEndDate();
            if (otherAssignmentStart.isAfter(otherAssignmentEnd)) {
                continue; // accepted after that vacancy's last shift ended: it books no day
            }
            if (!windowStart.isAfter(otherAssignmentEnd) && !otherAssignmentStart.isAfter(windowEnd)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The single Phase 1 transition: {@code DRAFT -> PUBLISHED}. A fail-closed gate - every check below
     * runs in order and throws on the FIRST failure; nothing is ever silently skipped just because a
     * rate happens to be missing.
     * <ol>
     *   <li>Must currently be {@code DRAFT}.</li>
     *   <li>If the shift is a night shift (touches the Payroll Settings night shift window in force today,
     *       starting value 22:00-06:00 - see {@link NightShiftWindow#overlaps}) and
     *       {@code transportSafetyConfirmed} is false, rejects.</li>
     *   <li>Payroll's pay checks and lock ({@link VacancyPayTermsService#lockAtPublish}): the Pay Structure
     *       version in force today, the minimum wage for the address's state and the designation's skill
     *       category, the minimum-wage check (not for Piece Rate), the Bonus and Salary EL legal minimums and every
     *       setting the engine needs. Any block is a 422 listing every problem; otherwise payroll saves the version,
     *       the complete values and the quote, in this transaction. {@code overtimeAllowed} without an active
     *       Overtime Pay is one of the blocks (plan §18 AJ-5).</li>
     *   <li>The trial (plan §18 AJ-6), and a refusal also rolls payroll's lock back: within the cap in force today
     *       ({@link #validateTrial}; the draft may have been saved under a higher one, and the trial can't change
     *       after publish), and it must fit inside the working days a worker can still join for (from day 1 of a
     *       worker joining now, plan §18 AO-Q4: the later of {@code startDate} and today, or the next day once that
     *       day's shift has ended), with time to spare: a trial is passed only by working longer than it
     *       ({@link #checkTrialFits}).</li>
     *   <li>ONLY for a {@code SALARY} or {@code DAILY} vacancy: the quote's gross pay per day (the pay rate plus the
     *       Benefits paid on top; Salary divided by the "salary minimum-wage check: days" setting) is compared
     *       against the designation's {@code maxDailyGrossPayCap}. When set and exceeded, resolves
     *       {@code GROSS_PAY_CAP_ENFORCEMENT}: {@code WARN} allows publishing with a warning on the response;
     *       {@code BLOCK} rejects, which also rolls payroll's lock back.</li>
     *   <li>Stamps {@code status = PUBLISHED} and {@code publishedAt}, writes a {@link VacancyStatusHistory} row
     *       ({@code DRAFT -> PUBLISHED}). Payroll's warnings (e.g. Overtime below the legal multiplier) come back
     *       on the response.</li>
     * </ol>
     */
    @Transactional
    public VacancyView publish(UUID id) {
        Vacancy vacancy = findForUpdateOrThrow(id);
        LocalDate today = LocalDate.now(clock);

        if (vacancy.getStatus() != VacancyStatus.DRAFT) {
            throw new BusinessRuleException(
                    "Only a DRAFT vacancy can be published (current status: " + vacancy.getStatus() + ").");
        }

        NightShiftWindow nightWindow = payrollSettingLookup.getNightShiftWindow(today);
        if (nightWindow.overlaps(vacancy.getShiftStartTime(), vacancy.getShiftEndTime()) && !vacancy.isTransportSafetyConfirmed()) {
            throw new BusinessRuleException("This is a night-shift vacancy (shift overlaps " + nightWindow.text()
                    + ") - transport safety must be confirmed before publishing.");
        }

        VacancyPayQuote quote = payTerms.lockAtPublish(vacancy.getId(), toPayFacts(vacancy), currentAdmin.id().orElse(null));
        validateTrial(vacancy.getVacancyType(), vacancy.getTrialPeriodDays(), vacancy.getTrialPeriodHours(), today);
        // The days a worker can still join for start on the day 1 of one accepted now (plan §18 AO-Q4).
        LocalDate firstJoinableDay = ShiftCalendar.firstEmployedDay(clock.instant(), vacancy.getStartDate(),
                vacancy.getShiftStartTime(), vacancy.getShiftEndTime(), clock.getZone());
        checkTrialFits(vacancy, firstJoinableDay, vacancy.getEndDate(), toMinutes(quote.payableHours()),
                "Shorten the trial or extend the vacancy.");
        List<String> warnings = new ArrayList<>(quote.warnings());

        // Gross-pay cap: SALARY/DAILY only - payroll gives no gross pay per day for HOURLY/PIECE_RATE, so the
        // designation's cap and the enforcement setting are never even read for those two types.
        if (quote.grossPayPerDay() != null) {
            DesignationSummary designation = designationLookup.get(vacancy.getDesignationId());
            BigDecimal cap = designation.maxDailyGrossPayCap();
            BigDecimal grossPerDay = quote.grossPayPerDay().setScale(2, RoundingMode.HALF_UP);
            if (cap != null && grossPerDay.compareTo(cap) > 0) {
                String enforcement = payrollSettingLookup.getChoice(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, today);
                String message = "Gross pay per day (" + grossPerDay
                        + ") exceeds this designation's maximum daily gross pay cap (" + cap + ").";
                if ("BLOCK".equals(enforcement)) {
                    throw new BusinessRuleException(message);
                }
                warnings.add(message + " Allowed to publish because GROSS_PAY_CAP_ENFORCEMENT is WARN.");
            }
        }

        vacancy.publish(clock.instant());
        vacancies.save(vacancy);
        statusHistory.save(new VacancyStatusHistory(vacancy.getId(), VacancyStatus.DRAFT, VacancyStatus.PUBLISHED, null,
                currentAdmin.id().orElse(null), currentAdmin.email().orElse(null)));
        return toView(vacancy, resolveCompanyNames(List.of(vacancy.getCompanyId())),
                resolveDesignationNames(List.of(vacancy.getDesignationId())), warnings);
    }

    /**
     * The vacancy's cost, from payroll's quote (the same engine as publish and payroll), and a total for its CURRENT
     * {@code headcountRequired} (always read live - headcount can increase after publish):
     * <ul>
     *   <li><strong>DRAFT</strong>: quoted on today's Pay Structure version with the vacancy's picks, exactly as
     *       {@link #publish} would quote it now ({@link VacancyPayTermsService#preview}).</li>
     *   <li><strong>Not DRAFT</strong>: quoted on the version and values payroll locked at publish
     *       ({@link VacancyPayTermsService#previewLocked}), with today's law and settings and the vacancy's CURRENT
     *       {@code payRate} (it may only have increased since).</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public VacancyCostPreviewView costPreview(UUID id) {
        Vacancy vacancy = findOrThrow(id);
        boolean locked = vacancy.getStatus() != VacancyStatus.DRAFT;
        VacancyPayFacts facts = toPayFacts(vacancy);
        VacancyPayQuote quote = locked ? payTerms.previewLocked(vacancy.getId(), facts) : payTerms.preview(facts);
        BigDecimal total = quote.totals().grandTotal().multiply(BigDecimal.valueOf(vacancy.getHeadcountRequired()))
                .setScale(2, RoundingMode.HALF_UP);
        return new VacancyCostPreviewView(vacancy.getId(), vacancy.getHeadcountRequired(), locked, quote, total);
    }

    /** The vacancy as payroll's quote needs it; {@code VacancyType} and {@code PayStructureType} share constant names. */
    static VacancyPayFacts toPayFacts(Vacancy vacancy) {
        return new VacancyPayFacts(payType(vacancy.getVacancyType()), vacancy.getCompanyId(),
                vacancy.getCompanyAddressId(), vacancy.getDesignationId(), vacancy.getPayRate(),
                vacancy.getShiftStartTime(), vacancy.getShiftEndTime(), vacancy.getLunchDurationMinutes(),
                vacancy.isLunchPaid(), toWeekOffDaySet(vacancy.getWeekOffDays()), vacancy.isOvertimeAllowed(),
                toPayValues(vacancy), null, null);
    }

    private static PayStructureType payType(VacancyType type) {
        return PayStructureType.valueOf(type.name());
    }

    private static List<VacancyPayChoice> toChoices(List<VacancyPayValue> values) {
        return values == null ? List.of() : values.stream()
                .map(v -> new VacancyPayChoice(v.componentId(), v.value(), v.startsAfterHours())).toList();
    }

    /** The vacancy's picks, ordered by component id so responses are stable. */
    private static List<VacancyPayValue> toPayValues(Vacancy vacancy) {
        return vacancy.getPayValues().stream()
                .sorted(Comparator.comparing(VacancyPayChoice::getPayComponentId))
                .map(c -> new VacancyPayValue(c.getPayComponentId(), c.getValue(), c.getStartsAfterHours()))
                .toList();
    }

    /**
     * Every transition this vacancy's status has ever gone through, newest first - an immutable audit
     * trail (see {@link VacancyStatusHistory}'s Javadoc), mirroring {@code CompanyService.listStatusHistory}'s
     * shape and implementation exactly.
     */
    @Transactional(readOnly = true)
    public PageResponse<VacancyStatusHistoryView> listStatusHistory(UUID id, Pageable pageable) {
        if (!vacancies.existsById(id)) {
            throw new ResourceNotFoundException("Vacancy not found");
        }
        Page<VacancyStatusHistory> page = statusHistory.findByVacancyIdOrderByCreatedAtDesc(id, pageable);
        Set<UUID> adminIds = page.getContent().stream()
                .map(VacancyStatusHistory::getChangedByAdminId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> namesById = adminActorLookup.findNames(adminIds);
        return PageResponse.from(page.map(h -> new VacancyStatusHistoryView(h.getId(), h.getFromStatus(), h.getToStatus(),
                h.getReason(), ActorRefs.fromAdminId(h.getChangedByAdminId(), namesById), h.getCreatedAt())));
    }

    /**
     * Hard-deletes a vacancy - ONLY while it is still {@code DRAFT} (nothing references it yet). Once
     * {@code PUBLISHED}, a vacancy is never deleted, only cancelled ({@code VacancyCancellationService}, step 2h).
     */
    @Transactional
    public void delete(UUID id) {
        Vacancy vacancy = findForUpdateOrThrow(id);
        if (vacancy.getStatus() != VacancyStatus.DRAFT) {
            throw new BusinessRuleException("Cannot delete a vacancy once it is published - a published vacancy can only "
                    + "be cancelled, not deleted (POST /api/v1/admin/vacancies/{id}/cancellation/preview).");
        }
        vacancies.delete(vacancy);
    }

    private Vacancy findOrThrow(UUID id) {
        return vacancies.findById(id).orElseThrow(() -> new ResourceNotFoundException("Vacancy not found"));
    }

    /** Every mutating method (update, publish, and - as a deliberate strengthening - delete) reads through this, never plain {@code findById} - see this class's Javadoc. */
    private Vacancy findForUpdateOrThrow(UUID id) {
        return vacancies.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Vacancy not found"));
    }

    /**
     * Batch-resolves company names for a page of vacancies in a single query regardless of how many
     * distinct companies are present (never once per row, never once per id either) - mirrors
     * {@code CompanyService.toExcel}'s identical industry-name resolution precedent. Falls back to a
     * generic label for an id that can no longer be resolved (e.g. a company soft-deleted after a
     * vacancy was created against it) via {@link CompanyLookupService#getExisting}, which simply omits
     * an unresolvable id rather than throwing - deliberately NOT a per-id {@code get()} + catch loop:
     * {@code get()}'s {@code ResourceNotFoundException} is thrown from a DIFFERENT bean's own
     * {@code @Transactional} boundary, so catching it here still leaves this method's ambient read
     * transaction marked rollback-only, failing the whole page with {@code UnexpectedRollbackException}
     * at commit even though the exception looked fully handled - same tolerant-of-missing contract as
     * {@code AdminActorLookupService.findNames}, achieved without that trap.
     */
    private Map<UUID, String> resolveCompanyNames(List<UUID> companyIds) {
        List<UUID> distinctIds = companyIds.stream().distinct().toList();
        Map<UUID, CompanySummary> existing = companyLookup.getExisting(distinctIds);
        Map<UUID, String> names = new HashMap<>();
        for (UUID companyId : distinctIds) {
            CompanySummary company = existing.get(companyId);
            names.put(companyId, company != null ? company.name() : "Unknown company");
        }
        return names;
    }

    /** Same batch, non-throwing approach as {@link #resolveCompanyNames} and for the identical reason. */
    private Map<UUID, String> resolveDesignationNames(List<UUID> designationIds) {
        List<UUID> distinctIds = designationIds.stream().distinct().toList();
        Map<UUID, DesignationSummary> existing = designationLookup.getExisting(distinctIds);
        Map<UUID, String> names = new HashMap<>();
        for (UUID designationId : distinctIds) {
            DesignationSummary designation = existing.get(designationId);
            names.put(designationId, designation != null ? designation.name() : "Unknown designation");
        }
        return names;
    }

    /** Single-record path (get/create/update) - resolves its own two names; at most 2 extra queries, the same accepted cost tier as {@code CompanyService.toView}'s own per-GET lookups. Never populates the publish-only {@code warnings} - see {@link VacancyView}'s own Javadoc. */
    private VacancyView toView(Vacancy vacancy) {
        return toView(vacancy, resolveCompanyNames(List.of(vacancy.getCompanyId())),
                resolveDesignationNames(List.of(vacancy.getDesignationId())));
    }

    /** Convenience overload used by every read path except {@link #publish} - {@code warnings} is publish-only (see {@link VacancyView}'s own Javadoc). */
    private static VacancyView toView(Vacancy vacancy, Map<UUID, String> companyNames, Map<UUID, String> designationNames) {
        return toView(vacancy, companyNames, designationNames, List.of());
    }

    private static VacancyView toView(Vacancy vacancy, Map<UUID, String> companyNames, Map<UUID, String> designationNames,
                                      List<String> warnings) {
        return new VacancyView(
                vacancy.getId(),
                vacancy.getVacancyCode(),
                vacancy.getCompanyId(),
                companyNames.get(vacancy.getCompanyId()),
                vacancy.getCompanyAddressId(),
                vacancy.getDesignationId(),
                designationNames.get(vacancy.getDesignationId()),
                vacancy.getVacancyType(),
                vacancy.getStatus(),
                vacancy.getHeadcountRequired(),
                vacancy.getHeadcountFilled(),
                vacancy.getPayRate(),
                vacancy.getStartDate(),
                vacancy.getEndDate(),
                vacancy.getShiftStartTime(),
                vacancy.getShiftEndTime(),
                vacancy.getLunchDurationMinutes(),
                vacancy.isLunchPaid(),
                vacancy.isFoodProvided(),
                toWeekOffDaySet(vacancy.getWeekOffDays()),
                vacancy.isOvertimeAllowed(),
                vacancy.getPayoutFrequency(),
                toPayValues(vacancy),
                vacancy.isTransportSafetyConfirmed(),
                vacancy.getTrialPeriodDays(),
                vacancy.getTrialPeriodHours(),
                vacancy.isTrialPeriodPaid(),
                vacancy.isAutoRefillEnabled(),
                vacancy.getMinimumRating(),
                vacancy.getFirstApplicantAt(),
                vacancy.getPublishedAt(),
                warnings,
                vacancy.getCreatedAt());
    }

    /** The vacancy's stored week-off day names as days. Package-private: direct assign reads them too. */
    static Set<DayOfWeek> toWeekOffDaySet(String[] weekOffDays) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (String day : weekOffDays) {
            days.add(DayOfWeek.valueOf(day));
        }
        return days;
    }

    /** See {@link Vacancy}'s class Javadoc: "validated as such at the service layer, not by this entity". */
    private static void validateWeekOffDays(List<String> weekOffDays) {
        for (String day : weekOffDays) {
            try {
                DayOfWeek.valueOf(day);
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new ValidationException("'" + day + "' is not a valid day of week (expected one of "
                        + Arrays.toString(DayOfWeek.values()) + ").");
            }
        }
    }

    /**
     * The trial's unit and cap (plan §18 AJ-6), run on {@link #create}, on {@link #update} while DRAFT and once more at
     * {@link #publish} against the cap in force that day (from publish on the trial is Tier 1, so it can't change any
     * more):
     * <ul>
     *   <li>A Salary trial is in days ({@code trialPeriodDays}), every other type's in paid hours
     *       ({@code trialPeriodHours}). A value in the other unit is refused (400) instead of being silently
     *       ignored as before.</li>
     *   <li>{@link PayrollSettingKey#TRIAL_MAX_DAYS_SALARY} / {@link PayrollSettingKey#TRIAL_MAX_HOURS_OTHER}: simple,
     *       global, always-seeded settings (unlike the minimum wage and the gross-pay cap, which need this vacancy's
     *       address state and designation and so wait for {@link #publish}), so they run on save too (422).</li>
     * </ul>
     * Whether the trial fits inside the vacancy's working days needs the shift's paid hours from payroll, so it is
     * checked at publish, and again when a published vacancy's start date moves later ({@link #checkTrialFits}).
     */
    private void validateTrial(VacancyType vacancyType, Integer trialPeriodDays, Integer trialPeriodHours, LocalDate asOf) {
        if (vacancyType == VacancyType.SALARY) {
            if (trialPeriodHours != null) {
                throw new ValidationException("'trialPeriodHours' is not used by a SALARY vacancy: its trial is set in "
                        + "days (trialPeriodDays). Leave trialPeriodHours empty.");
            }
            if (trialPeriodDays != null) {
                BigDecimal maxDays = payrollSettingLookup.getNumber(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, asOf);
                if (BigDecimal.valueOf(trialPeriodDays).compareTo(maxDays) > 0) {
                    throw new BusinessRuleException("'trialPeriodDays' (" + trialPeriodDays
                            + ") exceeds the maximum allowed for a SALARY vacancy (" + plainNumber(maxDays) + " days).");
                }
            }
            return;
        }
        if (trialPeriodDays != null) {
            throw new ValidationException("'trialPeriodDays' is only for a SALARY vacancy: a " + vacancyType
                    + " vacancy's trial is set in hours (trialPeriodHours). Leave trialPeriodDays empty.");
        }
        if (trialPeriodHours != null) {
            BigDecimal maxHours = payrollSettingLookup.getNumber(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, asOf);
            if (BigDecimal.valueOf(trialPeriodHours).compareTo(maxHours) > 0) {
                throw new BusinessRuleException("'trialPeriodHours' (" + trialPeriodHours
                        + ") exceeds the maximum allowed for a non-SALARY vacancy (" + plainNumber(maxHours) + " hours).");
            }
        }
    }

    /**
     * Refuses a trial no worker could ever pass (plan §18 AJ-6). The window is the days a worker can still join and
     * work, {@code from} to {@code to} (both included): at {@link #publish} from day 1 of a worker accepted now
     * ({@link ShiftCalendar#firstEmployedDay}, plan §18 AO-Q4: the later of {@code startDate} and today, or the next day
     * once that day's shift has ended - nobody can join before publish, so a shift already over never counts), and on
     * {@link #update} from a start date moved later. Its working days are those dates minus the week-off days (an overnight shift counts on the day
     * it starts). A trial is passed only by working LONGER than it (attendance's {@code isTrialPassed}: for a 4-hour
     * trial 4h00m is not yet passed, 4h01m is), so the window must offer more than the trial: a Salary trial needs more
     * working days than its days; any other type's trial needs more paid time than its hours, counting working days x
     * one shift's paid time (the shift minus an unpaid lunch, payroll's figure, plan §18 AJ-7). Paid time is compared
     * in whole minutes, so a shift like 7 h 40 min is exact. Counting stops as soon as the trial fits, so a long
     * vacancy costs no more than the trial's own length.
     *
     * <p>Examples: a 1-day vacancy with a 3-hour paid shift and a 4-hour trial is refused, and so is one with a 4-hour
     * paid shift (exactly the trial); a 2-day Salary trial is refused with 2 working days and accepted with 3.</p>
     *
     * @param paidMinutesPerShift one shift's paid minutes; {@code null} skips an hours trial (a Salary trial counts days)
     * @param fix                 the refusal's last sentence: what the admin can still change at this point
     */
    private static void checkTrialFits(Vacancy vacancy, LocalDate from, LocalDate to, Long paidMinutesPerShift,
                                       String fix) {
        Set<DayOfWeek> weekOffs = toWeekOffDaySet(vacancy.getWeekOffDays());
        if (vacancy.getVacancyType() == VacancyType.SALARY) {
            Integer trialDays = vacancy.getTrialPeriodDays();
            if (trialDays == null || trialDays == 0) {
                return;
            }
            rejectIfEnded(plural(trialDays, "day"), from, to);
            long workingDays = workingDays(from, to, weekOffs, trialDays + 1L);
            if (workingDays <= trialDays) {
                throw new BusinessRuleException("The trial (" + plural(trialDays, "day") + ") doesn't fit this vacancy: "
                        + window(from, to) + " it has " + plural(workingDays, "working day")
                        + " (week-off days not counted), and a worker passes a trial only by working longer than it. "
                        + fix);
            }
            return;
        }
        Integer trialHours = vacancy.getTrialPeriodHours();
        if (trialHours == null || trialHours == 0 || paidMinutesPerShift == null) {
            return;
        }
        if (paidMinutesPerShift <= 0) {
            throw new BusinessRuleException("The trial (" + plural(trialHours, "hour")
                    + ") can't be passed: this vacancy's shift has no paid hours.");
        }
        rejectIfEnded(plural(trialHours, "hour"), from, to);
        long trialMinutes = trialHours * 60L;
        // The fewest working days with MORE paid time than the trial.
        long daysNeeded = trialMinutes / paidMinutesPerShift + 1;
        long workingDays = workingDays(from, to, weekOffs, daysNeeded);
        if (workingDays * paidMinutesPerShift <= trialMinutes) {
            throw new BusinessRuleException("The trial (" + plural(trialHours, "hour") + ") doesn't fit this vacancy: "
                    + window(from, to) + " it has " + duration(workingDays * paidMinutesPerShift) + " of paid work ("
                    + plural(workingDays, "working day") + " x " + duration(paidMinutesPerShift)
                    + "), and a worker passes a trial only by working longer than it. " + fix);
        }
    }

    /**
     * At publish, a worker joining now would start after the vacancy's end date (it has passed, or its last shift has
     * ended), which leaves no day to work a trial in. {@link #update} never gets here: its dates are validated (the end
     * date never before the start date).
     */
    private static void rejectIfEnded(String trial, LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BusinessRuleException("The trial (" + trial + ") doesn't fit this vacancy: a worker joining now would "
                    + "start on " + from + ", after its end date (" + to + "), so no worker can work it. Extend the vacancy.");
        }
    }

    /** "1 day", "2 days", "1 working day", ... */
    private static String plural(long count, String unit) {
        return count + " " + unit + (count == 1 ? "" : "s");
    }

    /** "on 2026-12-01" or "from 2026-12-01 to 2026-12-03". */
    private static String window(LocalDate from, LocalDate to) {
        return from.equals(to) ? "on " + from : "from " + from + " to " + to;
    }

    /** Whole minutes as "3 h", "7 h 40 min" or "40 min". */
    private static String duration(long minutes) {
        long hours = minutes / 60;
        long rest = minutes % 60;
        if (rest == 0) {
            return hours + " h";
        }
        return hours == 0 ? rest + " min" : hours + " h " + rest + " min";
    }

    private static LocalDate latest(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    /** A setting's number as people write it: the NUMERIC(14,4) column gives 4.0000, printed 4 (and 10.0000 as 10, not 1E+1). */
    private static String plainNumber(BigDecimal number) {
        return number.stripTrailingZeros().toPlainString();
    }

    /** Payroll's paid hours back in whole minutes: exact, since payroll works them out from whole minutes (AJ-7). */
    private static Long toMinutes(BigDecimal payableHours) {
        return payableHours == null ? null
                : payableHours.multiply(SIXTY).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /**
     * One shift's paid minutes from payroll (AJ-7), for an hours trial; {@code null} for Salary, which counts days. The
     * shift and lunch are Tier 1, so this is the figure publish's quote was built from.
     */
    private Long paidMinutesPerShift(Vacancy vacancy) {
        return vacancy.getVacancyType() == VacancyType.SALARY ? null
                : payTerms.paidMinutesPerShift(vacancy.getShiftStartTime(), vacancy.getShiftEndTime(),
                        vacancy.getLunchDurationMinutes(), vacancy.isLunchPaid());
    }

    /** The days from {@code from} to {@code to} (both included) that are not week-off days, counting no further than {@code enough}. */
    private static long workingDays(LocalDate from, LocalDate to, Set<DayOfWeek> weekOffs, long enough) {
        if (weekOffs.size() == DayOfWeek.values().length) {
            return 0;
        }
        long count = 0;
        for (LocalDate day = from; !day.isAfter(to) && count < enough; day = day.plusDays(1)) {
            if (!weekOffs.contains(day.getDayOfWeek())) {
                count++;
            }
        }
        return count;
    }

    private static void rejectIfChanged(String fieldName, Object currentValue, Object newValue, String reason) {
        if (!Objects.equals(currentValue, newValue)) {
            throw new BusinessRuleException("'" + fieldName + "' " + reason + ".");
        }
    }

    /** BigDecimal needs its own comparison, never {@link Objects#equals} - two amounts that differ only in scale (e.g. "5" vs "5.00") are the SAME value and must be treated as a no-op, not a rejection. */
    private static void rejectIfBigDecimalChanged(String fieldName, BigDecimal currentValue, BigDecimal newValue, String reason) {
        if (!bigDecimalEquals(currentValue, newValue)) {
            throw new BusinessRuleException("'" + fieldName + "' " + reason + ".");
        }
    }

    private static boolean bigDecimalEquals(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.compareTo(b) == 0;
    }

    /** Compared as order-independent sets - two week-off lists naming the same days in a different order represent the same business state and must be treated as a no-op. */
    private static void rejectIfWeekOffDaysChanged(String[] currentValue, List<String> newValue) {
        Set<String> currentSet = Set.copyOf(Arrays.asList(currentValue));
        Set<String> newSet = Set.copyOf(newValue);
        if (!currentSet.equals(newSet)) {
            throw new BusinessRuleException("'weekOffDays' " + TIER1_REASON + ".");
        }
    }

    /** Server-generated, never user-supplied - same mechanism as {@code Company.companyCode}/{@code Worker.workerCode}: a dedicated Postgres sequence, never reused, never a join key. */
    private String generateVacancyCode() {
        return "VAC" + String.format("%07d", vacancies.nextVacancyCodeSequenceValue());
    }
}
