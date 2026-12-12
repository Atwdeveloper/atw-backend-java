package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateSummary;
import in.anytimework.atwbackend.payroll.application.lookup.PayComponentLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateLookupService;
import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistory;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistoryRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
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
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * <p><strong>{@link #publish} is a fail-closed gate, by design.</strong> Every one of its checks throws
 * {@link BusinessRuleException} (or lets {@link in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException}
 * propagate - a configuration gap on ATW's own side, deliberately a different HTTP status, see that
 * exception's own Javadoc) the instant a required rate or piece of config is missing or violated -
 * nothing is ever silently skipped or defaulted. The minimum-wage check now runs for all four
 * {@link VacancyType} values (closing the Phase 1 gap {@code VacancyType}'s own Javadoc used to flag),
 * hard-blocking SALARY/DAILY/HOURLY and only ever informational for PIECE_RATE. Employer PF/ESIC/
 * gratuity are each individually gated by this vacancy's designation ({@code pfEnabled}/{@code esicEnabled}/
 * {@code gratuityEnabled}) - zero, and never even resolved, when a designation has that contribution
 * switched off; the platform fee and GST are deliberately NOT part of this flow at all any more (see
 * {@link Vacancy}'s class Javadoc on {@code costBeforeFeePerWorkerSnapshot}) - both are a whole-month
 * wage-bill concept resolved only at monthly billing time.</p>
 *
 * <p><strong>Cross-module reads only, never a direct repository/entity reference</strong> - this class
 * depends on {@link CompanyLookupService}/{@link DesignationLookupService}/
 * {@link MinimumWageRateLookupService}/{@link PayrollRateLookupService}/{@link PayComponentLookupService},
 * the sanctioned {@code @NamedInterface} boundary of each owning module, exactly as {@code CompanyService}
 * itself depends on {@code IndustryLookupService}/{@code GeographyLookupService}.</p>
 */
@Service
public class VacancyService {

    /** Hardcoded night-shift window - belongs in a real {@code vacancy_setting} table once one exists (see {@link Vacancy}'s class Javadoc); there is no such table this phase. */
    private static final LocalTime NIGHT_WINDOW_START = LocalTime.of(22, 0);
    private static final LocalTime NIGHT_WINDOW_END = LocalTime.of(6, 0);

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
    private final MinimumWageRateLookupService minimumWageRateLookup;
    private final PayrollRateLookupService payrollRateLookup;
    private final PayComponentLookupService payComponentLookup;
    private final AdminActorLookupService adminActorLookup;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final VacancyAssignmentEndingService assignmentEndingService;
    private final CurrentAdmin currentAdmin;
    private final Clock clock;

    public VacancyService(VacancyRepository vacancies, VacancyStatusHistoryRepository statusHistory,
                          VacancyApplicationRepository applications, CompanyLookupService companyLookup,
                          DesignationLookupService designationLookup, MinimumWageRateLookupService minimumWageRateLookup,
                          PayrollRateLookupService payrollRateLookup, PayComponentLookupService payComponentLookup,
                          AdminActorLookupService adminActorLookup, VacancyAssignmentLookupService assignmentLookup,
                          VacancyAssignmentEndingService assignmentEndingService, CurrentAdmin currentAdmin, Clock clock) {
        this.vacancies = vacancies;
        this.statusHistory = statusHistory;
        this.applications = applications;
        this.companyLookup = companyLookup;
        this.designationLookup = designationLookup;
        this.minimumWageRateLookup = minimumWageRateLookup;
        this.payrollRateLookup = payrollRateLookup;
        this.payComponentLookup = payComponentLookup;
        this.adminActorLookup = adminActorLookup;
        this.assignmentLookup = assignmentLookup;
        this.assignmentEndingService = assignmentEndingService;
        this.currentAdmin = currentAdmin;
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
     * </ul>
     * Deliberately does NOT re-check {@code headcountRequired > 0}/{@code payRate > 0}/
     * {@code endDate >= startDate} (Bean Validation on the eventual request DTO, not this service - see
     * {@link CreateVacancyCommand}) and does NOT check the minimum-wage floor, bonus floor, or payroll
     * rate configuration - those are {@link #publish}-only, by design, so an admin can start drafting a
     * vacancy before every rate is configured.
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
        validateTrialPeriodCaps(command.vacancyType(), command.trialPeriodDays(), command.trialPeriodHours(), LocalDate.now(clock));

        Vacancy vacancy = new Vacancy(generateVacancyCode(), command.companyId(), command.companyAddressId(),
                command.designationId(), command.vacancyType(), command.headcountRequired(), command.payRate(),
                command.startDate(), command.endDate(), command.shiftStartTime(), command.shiftEndTime(),
                command.lunchDurationMinutes(), command.lunchPaid(), command.foodProvided(),
                weekOffDays.toArray(new String[0]), command.overtimeAllowed(), command.overtimeRateMultiplier(),
                command.overtimeMinimumHours(), command.overtimeBase(), command.payoutFrequency(), command.bonusPercent(),
                command.elAmount(), command.transportSafetyConfirmed(), command.trialPeriodDays(),
                command.trialPeriodHours(), command.trialPeriodPaid(), command.autoRefillEnabled(),
                command.minimumRating(), command.nightAllowanceAmount());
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
     */
    @Transactional
    public VacancyView update(UUID id, UpdateVacancyCommand command) {
        Vacancy vacancy = findForUpdateOrThrow(id);
        boolean tier1Locked = vacancy.getStatus() != VacancyStatus.DRAFT;
        boolean tier2Locked = tier1Locked && vacancy.getFirstApplicantAt() != null;

        List<String> weekOffDays = command.weekOffDays() == null ? List.of() : command.weekOffDays();
        validateWeekOffDays(weekOffDays);
        validateTrialPeriodCaps(command.vacancyType(), command.trialPeriodDays(), command.trialPeriodHours(), LocalDate.now(clock));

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
            rejectIfBigDecimalChanged("overtimeRateMultiplier", vacancy.getOvertimeRateMultiplier(), command.overtimeRateMultiplier(), TIER1_REASON);
            rejectIfChanged("overtimeMinimumHours", vacancy.getOvertimeMinimumHours(), command.overtimeMinimumHours(), TIER1_REASON);
            rejectIfChanged("overtimeBase", vacancy.getOvertimeBase(), command.overtimeBase(), TIER1_REASON);
            rejectIfChanged("payoutFrequency", vacancy.getPayoutFrequency(), command.payoutFrequency(), TIER1_REASON);
            rejectIfBigDecimalChanged("bonusPercent", vacancy.getBonusPercent(), command.bonusPercent(), TIER1_REASON);
            rejectIfBigDecimalChanged("elAmount", vacancy.getElAmount(), command.elAmount(), TIER1_REASON);
            rejectIfChanged("transportSafetyConfirmed", vacancy.isTransportSafetyConfirmed(), command.transportSafetyConfirmed(), TIER1_REASON);
        }

        if (tier2Locked) {
            rejectIfChanged("startDate", vacancy.getStartDate(), command.startDate(), TIER2_REASON);
            rejectIfChanged("trialPeriodDays", vacancy.getTrialPeriodDays(), command.trialPeriodDays(), TIER2_REASON);
            rejectIfChanged("trialPeriodHours", vacancy.getTrialPeriodHours(), command.trialPeriodHours(), TIER2_REASON);
            rejectIfChanged("trialPeriodPaid", vacancy.isTrialPeriodPaid(), command.trialPeriodPaid(), TIER2_REASON);
            rejectIfChanged("autoRefillEnabled", vacancy.isAutoRefillEnabled(), command.autoRefillEnabled(), TIER2_REASON);
            rejectIfBigDecimalChanged("minimumRating", vacancy.getMinimumRating(), command.minimumRating(), TIER2_REASON);
            rejectIfBigDecimalChanged("nightAllowanceAmount", vacancy.getNightAllowanceAmount(), command.nightAllowanceAmount(), TIER2_REASON);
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
                        + "Use the cancellation/shortening flow instead (not yet available this phase).");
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

        LocalDate previousEndDate = vacancy.getEndDate();

        vacancy.updateRoleAndLocation(command.designationId(), command.companyAddressId(), command.vacancyType());
        vacancy.updateShiftAndAmenities(command.shiftStartTime(), command.shiftEndTime(), command.lunchDurationMinutes(),
                command.lunchPaid(), command.foodProvided(), weekOffDays.toArray(new String[0]));
        vacancy.updatePayStructure(command.overtimeAllowed(), command.overtimeRateMultiplier(), command.overtimeMinimumHours(),
                command.overtimeBase(), command.payoutFrequency(), command.bonusPercent(), command.elAmount());
        vacancy.confirmTransportSafety(command.transportSafetyConfirmed());
        vacancy.updateEngagementTerms(command.startDate(), command.trialPeriodDays(), command.trialPeriodHours(),
                command.trialPeriodPaid(), command.autoRefillEnabled(), command.minimumRating(), command.nightAllowanceAmount());
        vacancy.updatePayRate(command.payRate());
        vacancy.updateHeadcountRequired(command.headcountRequired());
        vacancy.updateEndDate(command.endDate());

        // Extend-only once PUBLISHED (the precondition above already rejects any decrease), so reaching
        // here with an actual date change always means a genuine EXTENSION - see this method's own Javadoc
        // and resolveExtensionConflicts's.
        if (tier1Locked && command.endDate().isAfter(previousEndDate)) {
            resolveExtensionConflicts(vacancy, previousEndDate, command.endDate());
        }

        vacancies.save(vacancy);
        return toView(vacancy);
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
     * {@link VacancyAssignmentSummary#assignmentStartedAt()} through {@link VacancyAssignmentSummary#vacancyEndDate()} -
     * since {@code VacancyAssignmentSummary} deliberately carries no separate "worker-specific end date"
     * concept (a worker's own participation is governed by the vacancy's shared {@code endDate}, exactly
     * like this very rule).
     *
     * <p>On a genuine overlap: ends that worker's assignment HERE AND NOW via
     * {@link VacancyAssignmentEndingService#endAssignment} (reason {@link AssignmentEndedReason#EXTENSION_CONFLICT} -
     * see that enum's own Javadoc for why this is a new, more specific reason rather than
     * {@code VACANCY_ENDED}), which also raises an auto-refill signal if eligible (same entry point the
     * attendance module's own system-driven endings use - see {@code VacancyAssignmentLookupServiceImpl}).
     * This codebase has no mechanism for a FUTURE-dated/deferred assignment ending (every ending here is
     * recorded at the instant it is decided - see {@link AssignmentEndedReason#EXTENSION_CONFLICT}'s own
     * Javadoc), so "keeps his old end date" is realized as "his assignment ends now, with the vacancy's own
     * (already-extended) {@code endDate} giving the auto-refill signal a full runway to work with" rather
     * than literally continuing him on paper until the old date then stopping - a deliberate, documented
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
            LocalDate otherAssignmentStart = summary.assignmentStartedAt().atZone(clock.getZone()).toLocalDate();
            LocalDate otherAssignmentEnd = summary.vacancyEndDate();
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
     *   <li>Resolves the designation's {@code skillCategoryId} and the company address's {@code stateId},
     *       then the applicable {@link MinimumWageRateLookupService}. Missing entirely (including a
     *       designation with no skill category assigned - nothing to resolve a rate against) -> rejected.</li>
     *   <li>Minimum-wage check, for ALL FOUR {@link VacancyType} values: converts {@code payRate} to its
     *       hourly equivalent ({@link VacancyCostCalculator#toHourlyEquivalent}), subtracts the
     *       hourly-equivalent contribution of whichever pay components
     *       {@link PayComponentLookupService#wageBaseExcludedComponentCodes} currently flags
     *       ({@link VacancyCostCalculator#hourlyEquivalentWageBase}), and compares the result against the
     *       minimum wage rate's own hourly equivalent. Hard-blocks SALARY/DAILY/HOURLY; for PIECE_RATE
     *       this is never a hard block (no principled time basis exists for a per-piece rate) - the same
     *       figure is still computed and returned as an informational value only
     *       ({@code hourlyEquivalentWageBase} on the response).</li>
     *   <li>If {@code bonusPercent} is set (non-null; zero counts as "set"), it must be at least the
     *       current {@code STATUTORY_MIN_BONUS_PERCENT} payroll rate - missing entirely, or below it,
     *       both reject.</li>
     *   <li>If the shift is a night shift (overlaps the hardcoded 22:00-06:00 window - see
     *       {@link #isNightShift}) and {@code transportSafetyConfirmed} is false, rejects.</li>
     *   <li>Resolves employer PF/ESIC/gratuity percentages - each individually ZERO (never even resolved)
     *       when this vacancy's designation has the matching statutory switch disabled
     *       ({@code pfEnabled}/{@code esicEnabled}/{@code gratuityEnabled}), otherwise resolved from
     *       {@link PayrollRateLookupService} (employer PF is the sum of four sub-rates - EPF+EPS+EDLI+
     *       Admin). Computes the per-worker cost breakdown ({@link VacancyCostCalculator#calculate}),
     *       applying the {@code PF_WAGE_CEILING} to the PF base only.</li>
     *   <li>ONLY for a {@code SALARY} or {@code DAILY} vacancy (never {@code HOURLY}/{@code PIECE_RATE} -
     *       this whole check, including resolving the designation's cap and the enforcement setting, is
     *       skipped entirely for those two types, regardless of pay rate): {@code payRate + bonus + EL}
     *       (the fixed/known charges, NOT the statutory additions), converted to its DAILY equivalent
     *       ({@link VacancyCostCalculator#toDailyEquivalent} - a {@code SALARY} figure is divided by
     *       {@code standardMonthDays}, a {@code DAILY} figure is already daily), is compared against the
     *       designation's {@code maxDailyGrossPayCap}. When it is set and exceeded, resolves
     *       {@code GROSS_PAY_CAP_ENFORCEMENT}: {@code WARN} allows publishing with a warning surfaced on
     *       the response; {@code BLOCK} rejects with a {@link BusinessRuleException}.</li>
     *   <li>Stamps {@code status = PUBLISHED}, {@code publishedAt}, and every {@code cost*}/
     *       {@code minimumWageRateSnapshot} column from what was just resolved/computed - these never
     *       change again afterward even if the underlying rates change later (see {@link Vacancy#publish}).
     *       Writes a {@link VacancyStatusHistory} row ({@code DRAFT -> PUBLISHED}).</li>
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

        DesignationSummary designation = designationLookup.get(vacancy.getDesignationId());
        UUID stateId = companyLookup.addressStateIdIfBelongsToCompany(vacancy.getCompanyId(), vacancy.getCompanyAddressId())
                .orElseThrow(() -> new BusinessRuleException(
                        "Cannot resolve the state for this vacancy's company address. Configure a valid address before publishing."));
        Optional<MinimumWageRateSummary> minimumWageOpt = designation.skillCategoryId() == null
                ? Optional.empty()
                : minimumWageRateLookup.resolve(stateId, designation.skillCategoryId(), today);
        MinimumWageRateSummary minimumWage = minimumWageOpt.orElseThrow(() -> new BusinessRuleException(
                "No minimum wage rate configured for this state and skill category. Configure one before publishing."));

        BigDecimal standardMonthDays = payrollRateLookup.getRateValue(PayrollRateType.STANDARD_MONTH_DAYS, today);
        BigDecimal normalWorkingDayHours = payrollRateLookup.getRateValue(PayrollRateType.NORMAL_WORKING_DAY_HOURS, today);
        Set<String> excludedComponentCodes = payComponentLookup.wageBaseExcludedComponentCodes(today);

        BigDecimal hourlyEquivalentWageBase = VacancyCostCalculator.hourlyEquivalentWageBase(vacancy.getVacancyType(),
                vacancy.getPayRate(), vacancy.getBonusPercent(), vacancy.getElAmount(), excludedComponentCodes,
                standardMonthDays, normalWorkingDayHours);
        BigDecimal hourlyMinimumWage = VacancyCostCalculator.toHourlyEquivalent(minimumWage.minDailyRate(), VacancyType.DAILY,
                standardMonthDays, normalWorkingDayHours).setScale(2, RoundingMode.HALF_UP);
        // PIECE_RATE: deliberately never hard-blocked (no principled time basis for a per-piece rate - see
        // VacancyType's own class Javadoc) - hourlyEquivalentWageBase is still computed above and surfaced
        // on the response as an informational value only. Every other type is a hard block.
        if (vacancy.getVacancyType() != VacancyType.PIECE_RATE && hourlyEquivalentWageBase.compareTo(hourlyMinimumWage) < 0) {
            throw new BusinessRuleException("Hourly-equivalent pay rate (" + hourlyEquivalentWageBase
                    + "/hour, after excluding " + excludedComponentCodes + ") is below the minimum wage rate ("
                    + hourlyMinimumWage + "/hour) for this state and skill category.");
        }

        if (vacancy.getBonusPercent() != null) {
            BigDecimal minBonusPercent = payrollRateLookup.getRateValue(PayrollRateType.STATUTORY_MIN_BONUS_PERCENT, today);
            if (vacancy.getBonusPercent().compareTo(minBonusPercent) < 0) {
                throw new BusinessRuleException("Bonus percent (" + vacancy.getBonusPercent()
                        + "%) is below the statutory minimum bonus of " + minBonusPercent + "%.");
            }
        }

        if (isNightShift(vacancy.getShiftStartTime(), vacancy.getShiftEndTime()) && !vacancy.isTransportSafetyConfirmed()) {
            throw new BusinessRuleException("This is a night-shift vacancy (shift overlaps " + NIGHT_WINDOW_START + "-"
                    + NIGHT_WINDOW_END + ") - transport safety must be confirmed before publishing.");
        }

        CostPercentages percentages = resolveCostPercentages(designation, today);
        BigDecimal pfWageCeiling = payrollRateLookup.getRateValue(PayrollRateType.PF_WAGE_CEILING, today);
        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(vacancy.getVacancyType(), vacancy.getPayRate(),
                vacancy.getBonusPercent(), vacancy.getElAmount(), percentages.pf(), percentages.esi(), percentages.gratuity(),
                pfWageCeiling, standardMonthDays, normalWorkingDayHours);

        List<String> warnings = new ArrayList<>();
        // Gross-pay cap: SALARY/DAILY only - never even resolves the designation's cap or the
        // enforcement setting for HOURLY/PIECE_RATE, regardless of pay rate (see this method's own
        // Javadoc). Always compared on a DAILY basis: a SALARY vacancy's monthly rate+bonus+EL is
        // converted down via VacancyCostCalculator.toDailyEquivalent before the comparison; DAILY is
        // already daily and passes through unchanged.
        if (vacancy.getVacancyType() == VacancyType.SALARY || vacancy.getVacancyType() == VacancyType.DAILY) {
            if (designation.maxDailyGrossPayCap() != null) {
                BigDecimal grossPayForCap = breakdown.rate().add(breakdown.bonus()).add(breakdown.el());
                BigDecimal dailyGrossPayForCap = VacancyCostCalculator.toDailyEquivalent(grossPayForCap,
                        vacancy.getVacancyType(), standardMonthDays);
                if (dailyGrossPayForCap.compareTo(designation.maxDailyGrossPayCap()) > 0) {
                    String enforcement = payrollRateLookup.getSettingValue(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, today);
                    String message = "Gross pay per day (" + dailyGrossPayForCap
                            + ") exceeds this designation's maximum daily gross pay cap (" + designation.maxDailyGrossPayCap() + ").";
                    if ("BLOCK".equals(enforcement)) {
                        throw new BusinessRuleException(message);
                    }
                    warnings.add(message + " Allowed to publish because GROSS_PAY_CAP_ENFORCEMENT is WARN.");
                }
            }
        }

        vacancy.publish(clock.instant(), minimumWage.minDailyRate(), percentages.pf(), percentages.esi(),
                percentages.gratuity(), breakdown.subtotal());
        vacancies.save(vacancy);
        statusHistory.save(new VacancyStatusHistory(vacancy.getId(), VacancyStatus.DRAFT, VacancyStatus.PUBLISHED, null,
                currentAdmin.id().orElse(null), currentAdmin.email().orElse(null)));
        return toView(vacancy, resolveCompanyNames(List.of(vacancy.getCompanyId())),
                resolveDesignationNames(List.of(vacancy.getDesignationId())), hourlyEquivalentWageBase, warnings);
    }

    /**
     * The per-worker cost breakdown and a grand total for this vacancy's CURRENT {@code headcountRequired}
     * (always read live - see {@link VacancyCostPreviewView}'s own Javadoc for why this is never a stored,
     * pre-multiplied figure). Works identically for a {@code DRAFT} vacancy and a {@code PUBLISHED} one,
     * without duplicating the per-component formula - both paths call the exact same
     * {@link VacancyCostCalculator#calculate}; only the SOURCE of the pf/esi/gratuity percentages differs:
     * <ul>
     *   <li><strong>DRAFT</strong>: resolved fresh, exactly like {@link #publish} would right now -
     *       today's payroll rates, gated by the designation's CURRENT statutory switches.</li>
     *   <li><strong>Not DRAFT</strong> (published, or - once Phase 2 implements those transitions -
     *       cancelled/completed): the percentages {@link Vacancy#publish} already stamped and froze are
     *       reused verbatim, never re-resolved - re-resolving today's rates for an already-published
     *       vacancy would silently drift its compliance snapshot, exactly what {@link Vacancy#publish}'s
     *       own Javadoc says never happens. This vacancy's CURRENT {@code payRate}/{@code bonusPercent}/
     *       {@code elAmount} are still used, though (not whatever they were at publish time) - {@code
     *       payRate} may have increased since (Tier 1 fields cannot change after publish at all), so this
     *       preview naturally reflects a since-increased rate while still honoring the locked percentages.</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public VacancyCostPreviewView costPreview(UUID id) {
        Vacancy vacancy = findOrThrow(id);
        LocalDate today = LocalDate.now(clock);
        BigDecimal standardMonthDays = payrollRateLookup.getRateValue(PayrollRateType.STANDARD_MONTH_DAYS, today);
        BigDecimal normalWorkingDayHours = payrollRateLookup.getRateValue(PayrollRateType.NORMAL_WORKING_DAY_HOURS, today);
        BigDecimal pfWageCeiling = payrollRateLookup.getRateValue(PayrollRateType.PF_WAGE_CEILING, today);

        CostPercentages percentages;
        if (vacancy.getStatus() == VacancyStatus.DRAFT) {
            percentages = resolveCostPercentages(designationLookup.get(vacancy.getDesignationId()), today);
        } else {
            // Locked at publish time - see this method's own Javadoc for why these are reused verbatim.
            percentages = new CostPercentages(zeroIfNull(vacancy.getCostPfPercentUsed()),
                    zeroIfNull(vacancy.getCostEsiPercentUsed()), zeroIfNull(vacancy.getCostGratuityPercentUsed()));
        }

        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(vacancy.getVacancyType(), vacancy.getPayRate(),
                vacancy.getBonusPercent(), vacancy.getElAmount(), percentages.pf(), percentages.esi(), percentages.gratuity(),
                pfWageCeiling, standardMonthDays, normalWorkingDayHours);
        BigDecimal grandTotal = breakdown.subtotal().multiply(BigDecimal.valueOf(vacancy.getHeadcountRequired()))
                .setScale(2, RoundingMode.HALF_UP);
        return new VacancyCostPreviewView(vacancy.getId(), vacancy.getHeadcountRequired(), breakdown.rate(), breakdown.bonus(),
                breakdown.el(), breakdown.employerPf(), breakdown.employerEsi(), breakdown.gratuity(), breakdown.subtotal(),
                grandTotal);
    }

    /** Employer PF/ESIC/gratuity percentages, each zero (and never resolved at all) when this designation has that statutory switch disabled - see {@link #publish}'s own Javadoc. */
    private CostPercentages resolveCostPercentages(DesignationSummary designation, LocalDate asOf) {
        BigDecimal pf = designation.pfEnabled() ? resolveEmployerPfPercent(asOf) : BigDecimal.ZERO;
        BigDecimal esi = designation.esicEnabled()
                ? payrollRateLookup.getRateValue(PayrollRateType.EMPLOYER_ESIC_PERCENT, asOf) : BigDecimal.ZERO;
        BigDecimal gratuity = designation.gratuityEnabled()
                ? payrollRateLookup.getRateValue(PayrollRateType.GRATUITY_PERCENT, asOf) : BigDecimal.ZERO;
        return new CostPercentages(pf, esi, gratuity);
    }

    /** "Employer PF" is 4 separate statutory sub-rates (EPF+EPS+EDLI+PF admin charges) that together make up the one percentage this module calculates employer PF cost from. */
    private BigDecimal resolveEmployerPfPercent(LocalDate asOf) {
        return payrollRateLookup.getRateValue(PayrollRateType.EMPLOYER_EPF_PERCENT, asOf)
                .add(payrollRateLookup.getRateValue(PayrollRateType.EMPLOYER_EPS_PERCENT, asOf))
                .add(payrollRateLookup.getRateValue(PayrollRateType.EMPLOYER_EDLI_PERCENT, asOf))
                .add(payrollRateLookup.getRateValue(PayrollRateType.EMPLOYER_PF_ADMIN_PERCENT, asOf));
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    /** The three percentages {@link #publish}/{@link #costPreview} resolve/reuse - never exposed outside this class. */
    private record CostPercentages(BigDecimal pf, BigDecimal esi, BigDecimal gratuity) {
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
     * {@code PUBLISHED}, a vacancy is never deleted, only cancelled - cancellation itself is Phase 2, not
     * built this round, but this is not a bug/omission: the rejection message says so explicitly.
     */
    @Transactional
    public void delete(UUID id) {
        Vacancy vacancy = findForUpdateOrThrow(id);
        if (vacancy.getStatus() != VacancyStatus.DRAFT) {
            throw new BusinessRuleException("Cannot delete a vacancy once it is published - a published vacancy can only "
                    + "be cancelled, not deleted (cancellation is not yet available this phase).");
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

    /** Single-record path (get/create/update) - resolves its own two names; at most 2 extra queries, the same accepted cost tier as {@code CompanyService.toView}'s own per-GET lookups. Never populates the publish-only informational fields - see {@link VacancyView}'s own Javadoc. */
    private VacancyView toView(Vacancy vacancy) {
        return toView(vacancy, resolveCompanyNames(List.of(vacancy.getCompanyId())),
                resolveDesignationNames(List.of(vacancy.getDesignationId())));
    }

    /** Convenience overload used by every read path except {@link #publish} - always empty/null for the two publish-only informational fields (see {@link VacancyView}'s own Javadoc). */
    private static VacancyView toView(Vacancy vacancy, Map<UUID, String> companyNames, Map<UUID, String> designationNames) {
        return toView(vacancy, companyNames, designationNames, null, List.of());
    }

    private static VacancyView toView(Vacancy vacancy, Map<UUID, String> companyNames, Map<UUID, String> designationNames,
                                      BigDecimal hourlyEquivalentWageBase, List<String> warnings) {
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
                vacancy.getOvertimeRateMultiplier(),
                vacancy.getOvertimeMinimumHours(),
                vacancy.getOvertimeBase(),
                vacancy.getPayoutFrequency(),
                vacancy.getBonusPercent(),
                vacancy.getElAmount(),
                vacancy.isTransportSafetyConfirmed(),
                vacancy.getTrialPeriodDays(),
                vacancy.getTrialPeriodHours(),
                vacancy.isTrialPeriodPaid(),
                vacancy.isAutoRefillEnabled(),
                vacancy.getMinimumRating(),
                vacancy.getNightAllowanceAmount(),
                vacancy.getFirstApplicantAt(),
                vacancy.getPublishedAt(),
                vacancy.getMinimumWageRateSnapshot(),
                vacancy.getCostPfPercentUsed(),
                vacancy.getCostEsiPercentUsed(),
                vacancy.getCostGratuityPercentUsed(),
                vacancy.getCostBeforeFeePerWorkerSnapshot(),
                hourlyEquivalentWageBase,
                warnings,
                vacancy.getCreatedAt());
    }

    private static Set<DayOfWeek> toWeekOffDaySet(String[] weekOffDays) {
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
     * Enforces {@link PayrollRateType#TRIAL_MAX_DAYS_SALARY}/{@link PayrollRateType#TRIAL_MAX_HOURS_OTHER} -
     * simple, global, always-seeded constants (unlike minimum-wage/gross-pay-cap, which need THIS vacancy's
     * own company-address-state/designation-skill-category to resolve and are therefore deferred to {@link
     * #publish}) - so, unlike those two, this runs at {@link #create}/{@link #update} time too. Running it
     * at update time as well (not only create) closes a gap a TIER2 field change would otherwise leave open:
     * {@code trialPeriodDays}/{@code trialPeriodHours} stay freely editable once published but before the
     * first applicant, so a value that was valid at create time could otherwise be changed past the cap
     * without ever being re-validated.
     */
    private void validateTrialPeriodCaps(VacancyType vacancyType, Integer trialPeriodDays, Integer trialPeriodHours, LocalDate asOf) {
        if (vacancyType == VacancyType.SALARY && trialPeriodDays != null) {
            BigDecimal maxDays = payrollRateLookup.getRateValue(PayrollRateType.TRIAL_MAX_DAYS_SALARY, asOf);
            if (BigDecimal.valueOf(trialPeriodDays).compareTo(maxDays) > 0) {
                throw new BusinessRuleException("'trialPeriodDays' (" + trialPeriodDays
                        + ") exceeds the maximum allowed for a SALARY vacancy (" + maxDays + " days).");
            }
        }
        if (vacancyType != VacancyType.SALARY && trialPeriodHours != null) {
            BigDecimal maxHours = payrollRateLookup.getRateValue(PayrollRateType.TRIAL_MAX_HOURS_OTHER, asOf);
            if (BigDecimal.valueOf(trialPeriodHours).compareTo(maxHours) > 0) {
                throw new BusinessRuleException("'trialPeriodHours' (" + trialPeriodHours
                        + ") exceeds the maximum allowed for a non-SALARY vacancy (" + maxHours + " hours).");
            }
        }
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

    /**
     * True if the shift {@code [shiftStart, shiftEnd)} overlaps the hardcoded night window
     * {@code [22:00, 06:00)} AT ALL (i.e. any part of the shift happens at night) - not "is the entire
     * shift at night". Both the shift and the night window may themselves cross midnight (e.g. a
     * 22:00-06:00 shift, or the night window itself), so both are expanded into one or two non-wrapping
     * minute-of-day ranges before a standard linear overlap test. A degenerate zero-length shift
     * ({@code shiftStart == shiftEnd}) is conservatively treated as spanning the full 24 hours - failing
     * toward "this needs a transport-safety check" rather than silently assuming no overlap, the safer
     * failure mode for a safety rule.
     */
    private static boolean isNightShift(LocalTime shiftStart, LocalTime shiftEnd) {
        for (int[] shiftRange : toMinuteRanges(shiftStart, shiftEnd)) {
            for (int[] nightRange : toMinuteRanges(NIGHT_WINDOW_START, NIGHT_WINDOW_END)) {
                if (shiftRange[0] < nightRange[1] && nightRange[0] < shiftRange[1]) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Expands a possibly-midnight-crossing {@code [start, end)} interval into 1-2 non-wrapping minute-of-day ranges on a [0, 1440] line. */
    private static List<int[]> toMinuteRanges(LocalTime start, LocalTime end) {
        int startMinute = start.toSecondOfDay() / 60;
        int endMinute = end.toSecondOfDay() / 60;
        if (startMinute < endMinute) {
            return List.of(new int[]{startMinute, endMinute});
        }
        return List.of(new int[]{startMinute, 1440}, new int[]{0, endMinute});
    }

    /** Server-generated, never user-supplied - same mechanism as {@code Company.companyCode}/{@code Worker.workerCode}: a dedicated Postgres sequence, never reused, never a join key. */
    private String generateVacancyCode() {
        return "VAC" + String.format("%07d", vacancies.nextVacancyCodeSequenceValue());
    }
}
