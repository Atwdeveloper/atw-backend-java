package in.anytimework.atwbackend.vacancy.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * A company's posting for one or more workers under a given {@link in.anytimework.atwbackend.masterdata.domain.Designation}
 * - its full pay/shift/benefit terms, headcount, and lifecycle ({@link VacancyStatus}). {@code companyId}/
 * {@code companyAddressId}/{@code designationId} are plain UUIDs into other modules, validated via
 * each module's lookup service at the application layer - never a JPA relationship, same reasoning as
 * {@code Worker.industryId}/{@code Company.industryId}. {@code companyId} is kept alongside
 * {@code companyAddressId} purely as a fast tenant-scoping filter column, even though the address
 * already implies its company - see {@code V45__vacancy.sql}'s own comment for why a composite
 * database foreign key (not expressed here; nothing to map, it constrains the two raw columns, not a
 * Java relationship) is what actually keeps the two from disagreeing.
 *
 * <p><strong>No soft delete</strong> (unlike most entities in this codebase): a {@code DRAFT} vacancy
 * is meant to be hard-deleted outright (nothing references it yet), and once {@link VacancyStatus#PUBLISHED}
 * a vacancy is never deleted at all, only cancelled - see {@link VacancyStatus}'s own Javadoc for the
 * full lifecycle. There is accordingly no {@code deletedAt} column and no {@code markDeleted} method
 * here.</p>
 *
 * <p><strong>Field locking - the heart of this entity.</strong> Enforced by the service layer against
 * a pessimistically-locked, freshly-read row on every update (see {@link VacancyRepository#findByIdForUpdate}) -
 * this entity's mutator methods below perform no locking/tier checks themselves, by the same
 * "dumb setter, service owns the rule" convention as {@code Company#changeStatus}/{@code Worker#changeStatus}.
 * They are grouped below to mirror the three rule tiers exactly, so the service's validation and this
 * entity's API read as the same shape:
 * <ul>
 *   <li><strong>Tier 1</strong> - locks the instant {@code status} first becomes {@code PUBLISHED}:
 *       {@link #updateRoleAndLocation}, {@link #updateShiftAndAmenities}, {@link #updatePayTerms},
 *       {@link #confirmTransportSafety}, {@link #updateTrial} (the trial locks at publish, spec §6.4; plan §18
 *       AJ-6 - it used to lock at the first join).</li>
 *   <li><strong>Tier 2</strong> - locks only once {@code PUBLISHED} <em>and</em> {@link #getFirstApplicantAt()}
 *       is non-null (i.e. at least one worker has joined): {@link #updateEngagementTerms}. {@code
 *       autoRefillEnabled} is grouped here (not Tier 1) by analogy to the rest of this method's fields -
 *       whether a departed worker's slot is automatically refilled is only ever relevant once a worker
 *       has actually engaged with this vacancy in the first place, exactly the class of concern Tier 2
 *       exists for, unlike Tier 1's fixed-at-publish role/pay/shift structure.</li>
 *   <li><strong>Directional, forever once {@code PUBLISHED}</strong> (freely bidirectional while
 *       {@code DRAFT}, like any other field): {@link #updatePayRate} (increase-only),
 *       {@link #updateHeadcountRequired} (increase-only, never below {@code headcountFilled}),
 *       {@link #updateEndDate} (extend-only, never earlier). These compare against the row's OWN
 *       previous persisted value - a rule only the service can apply, not a plain setter.</li>
 *   <li><strong>System-maintained only, never part of any update REQUEST</strong> (i.e. never a field on
 *       {@code UpdateVacancyCommand}, unlike every field above): {@code headcountFilled} - starts at 0
 *       (see constructor) and is mutated ONLY by {@link #incrementHeadcountFilled}/
 *       {@link #decrementHeadcountFilled}, called exclusively by {@code VacancyApplicationService}'s
 *       direct-assign/remove-worker flows (see that class's own Javadoc) - never by any admin request
 *       that edits a vacancy's own fields.</li>
 * </ul>
 *
 * <p>{@code firstApplicantAt} is non-null from the instant {@code VacancyApplicationService.directAssign}
 * records this vacancy's first-ever accepted application onward (see {@link #markFirstApplicant}) - still
 * {@code null} for any vacancy nothing has ever been assigned to. {@code publishedAt} is stamped exactly once, by
 * {@link #publish}.</p>
 *
 * <p><strong>Pay terms (payroll redesign step 1e).</strong> The vacancy keeps only its pay rate, "overtime allowed",
 * the payout frequency (copied from its type's {@link VacancyTypeRule} by the service, step 1g) and the company's
 * picks ({@link #getPayValues()}, table {@code vacancy_pay_value}) for the Benefits and Extra Pay
 * of its type's Pay Structure; a component without a pick gets the Pay Structure's default. Payroll owns everything
 * else: it checks the picks, quotes the cost, and at publish locks the version, the complete values and the quote in
 * its own tables ({@code vacancy_pay_structure}, {@code vacancy_pay_component_value}). The old per-vacancy bonus %,
 * EL, overtime terms, night allowance and the cost snapshot columns were dropped by V73.</p>
 *
 * <p>{@code shiftStartTime}/{@code shiftEndTime} are plain time-of-day values (a recurring daily
 * shift, not tied to a calendar date) - whether the shift is a night shift is computed from them at
 * publish time against Payroll Settings' night shift window, not persisted here. {@code weekOffDays} is a native Postgres text array (same
 * mapping mechanism as {@code faceauth.domain.WorkerFaceEnrollment.embedding}) holding
 * {@link java.time.DayOfWeek} constant names (e.g. {@code "SUNDAY"}) - validated as such at the service
 * layer, not by this entity.</p>
 */
@Getter
@Entity
@Table(name = "vacancy")
public class Vacancy extends BaseEntity {

    @Column(name = "vacancy_code", nullable = false, unique = true, length = 20)
    private String vacancyCode;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "company_address_id", nullable = false)
    private UUID companyAddressId;

    /** Plain UUID into masterdata's {@code Designation} - see class Javadoc for why this is never a JPA relationship. */
    @Column(name = "designation_id", nullable = false)
    private UUID designationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "vacancy_type", nullable = false, length = 20)
    private VacancyType vacancyType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private VacancyStatus status;

    @Column(name = "headcount_required", nullable = false)
    private int headcountRequired;

    /** System-maintained only - see class Javadoc. Starts at 0; mutated only via {@link #incrementHeadcountFilled}/{@link #decrementHeadcountFilled}. */
    @Column(name = "headcount_filled", nullable = false)
    private int headcountFilled;

    @Column(name = "pay_rate", nullable = false, precision = 10, scale = 2)
    private BigDecimal payRate;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "shift_start_time", nullable = false)
    private LocalTime shiftStartTime;

    @Column(name = "shift_end_time", nullable = false)
    private LocalTime shiftEndTime;

    @Column(name = "lunch_duration_minutes", nullable = false)
    private int lunchDurationMinutes;

    @Column(name = "lunch_paid", nullable = false)
    private boolean lunchPaid;

    @Column(name = "food_provided", nullable = false)
    private boolean foodProvided;

    /** See class Javadoc: a Postgres {@code varchar(10)[]} of {@link java.time.DayOfWeek} constant names. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "week_off_days", nullable = false, columnDefinition = "varchar(10)[]")
    private String[] weekOffDays;

    @Column(name = "overtime_allowed", nullable = false)
    private boolean overtimeAllowed;

    /** Copied from the type's {@link VacancyTypeRule} by the service on every save while DRAFT; Tier 1. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payout_frequency", nullable = false, length = 20)
    private PayoutFrequency payoutFrequency;

    @Column(name = "transport_safety_confirmed", nullable = false)
    private boolean transportSafetyConfirmed;

    /** Salary only: the trial in days. Tier 1 (see {@link #updateTrial}). */
    @Column(name = "trial_period_days")
    private Integer trialPeriodDays;

    /** Daily, Hourly and Piece Rate only: the trial in paid hours. Tier 1 (see {@link #updateTrial}). */
    @Column(name = "trial_period_hours")
    private Integer trialPeriodHours;

    @Column(name = "trial_period_paid", nullable = false)
    private boolean trialPeriodPaid;

    /** Tier 2 - see class Javadoc for why this is grouped with {@link #updateEngagementTerms} rather than Tier 1. Defaults true (see constructor). */
    @Column(name = "auto_refill_enabled", nullable = false)
    private boolean autoRefillEnabled;

    @Column(name = "minimum_rating", precision = 2, scale = 1)
    private BigDecimal minimumRating;

    /** Non-null the instant Phase 2's direct-assign logic records the first worker joining; gates Tier 2. Always null this phase. */
    @Column(name = "first_applicant_at")
    private Instant firstApplicantAt;

    /** Stamped once by {@link #publish}; never changes again. */
    @Column(name = "published_at")
    private Instant publishedAt;

    /**
     * The company's picks for its Pay Structure's Benefits and Extra Pay (table {@code vacancy_pay_value}). Tier 1:
     * fixed once published, when payroll locks the complete values. Loaded in batches, so a page of vacancies reads
     * them in one query, not one per row.
     */
    @ElementCollection
    @BatchSize(size = 100)
    @CollectionTable(name = "vacancy_pay_value", joinColumns = @JoinColumn(name = "vacancy_id"))
    private Set<VacancyPayChoice> payValues = new HashSet<>();

    protected Vacancy() {
        // required by JPA
    }

    /**
     * Always starts {@link VacancyStatus#DRAFT} with {@code headcountFilled = 0} and every snapshot/
     * publish-time column {@code null} - every field below is freely editable while {@code DRAFT} (no
     * lock tier applies yet), so a single constructor taking the full create-time shape (rather than a
     * builder - this codebase's entities use plain constructors throughout, see {@code Worker}/
     * {@code Company}) is the simplest faithful representation of "a new draft vacancy". {@code vacancyCode}
     * is server-generated by the caller (see {@link VacancyRepository#nextVacancyCodeSequenceValue()},
     * mirroring {@code CompanyService.generateCompanyCode}) before this constructor runs.
     */
    public Vacancy(String vacancyCode, UUID companyId, UUID companyAddressId, UUID designationId,
                   VacancyType vacancyType, int headcountRequired, BigDecimal payRate, LocalDate startDate,
                   LocalDate endDate, LocalTime shiftStartTime, LocalTime shiftEndTime, int lunchDurationMinutes,
                   boolean lunchPaid, boolean foodProvided, String[] weekOffDays, boolean overtimeAllowed,
                   PayoutFrequency payoutFrequency, Collection<VacancyPayChoice> payValues,
                   boolean transportSafetyConfirmed, Integer trialPeriodDays, Integer trialPeriodHours,
                   boolean trialPeriodPaid, boolean autoRefillEnabled, BigDecimal minimumRating) {
        this.vacancyCode = vacancyCode;
        this.companyId = companyId;
        this.companyAddressId = companyAddressId;
        this.designationId = designationId;
        this.vacancyType = vacancyType;
        this.status = VacancyStatus.DRAFT;
        this.headcountRequired = headcountRequired;
        this.headcountFilled = 0;
        this.payRate = payRate;
        this.startDate = startDate;
        this.endDate = endDate;
        this.shiftStartTime = shiftStartTime;
        this.shiftEndTime = shiftEndTime;
        this.lunchDurationMinutes = lunchDurationMinutes;
        this.lunchPaid = lunchPaid;
        this.foodProvided = foodProvided;
        this.weekOffDays = weekOffDays != null ? weekOffDays : new String[0];
        this.overtimeAllowed = overtimeAllowed;
        this.payoutFrequency = payoutFrequency;
        replacePayValues(payValues);
        this.transportSafetyConfirmed = transportSafetyConfirmed;
        this.trialPeriodDays = trialPeriodDays;
        this.trialPeriodHours = trialPeriodHours;
        this.trialPeriodPaid = trialPeriodPaid;
        this.autoRefillEnabled = autoRefillEnabled;
        this.minimumRating = minimumRating;
    }

    // ---- Tier 1: locks forever the instant status first becomes PUBLISHED ----

    /** What/where the role is. Tier 1 - see class Javadoc. */
    public void updateRoleAndLocation(UUID designationId, UUID companyAddressId, VacancyType vacancyType) {
        this.designationId = designationId;
        this.companyAddressId = companyAddressId;
        this.vacancyType = vacancyType;
    }

    /** What a working day/week looks like. Tier 1 - see class Javadoc. */
    public void updateShiftAndAmenities(LocalTime shiftStartTime, LocalTime shiftEndTime, int lunchDurationMinutes,
                                        boolean lunchPaid, boolean foodProvided, String[] weekOffDays) {
        this.shiftStartTime = shiftStartTime;
        this.shiftEndTime = shiftEndTime;
        this.lunchDurationMinutes = lunchDurationMinutes;
        this.lunchPaid = lunchPaid;
        this.foodProvided = foodProvided;
        this.weekOffDays = weekOffDays != null ? weekOffDays : new String[0];
    }

    /** How pay beyond the base rate works: overtime allowed, payout frequency (from the type's rule) and the company's picks. Tier 1 - see class Javadoc. */
    public void updatePayTerms(boolean overtimeAllowed, PayoutFrequency payoutFrequency,
                               Collection<VacancyPayChoice> payValues) {
        this.overtimeAllowed = overtimeAllowed;
        this.payoutFrequency = payoutFrequency;
        replacePayValues(payValues);
    }

    /** The company's picks, read-only; see the field's Javadoc. */
    public Set<VacancyPayChoice> getPayValues() {
        return Collections.unmodifiableSet(payValues);
    }

    private void replacePayValues(Collection<VacancyPayChoice> newValues) {
        Set<VacancyPayChoice> next = newValues == null ? Set.of() : Set.copyOf(newValues);
        if (!payValues.equals(next)) {
            payValues.clear();
            payValues.addAll(next);
        }
    }

    /** Standalone (not folded into {@link #updatePayTerms}) because publish-time night-shift validation reads it directly. Tier 1 - see class Javadoc. */
    public void confirmTransportSafety(boolean transportSafetyConfirmed) {
        this.transportSafetyConfirmed = transportSafetyConfirmed;
    }

    /** The trial: days for Salary, paid hours for the other types (the service refuses the other unit). Tier 1 - see class Javadoc. */
    public void updateTrial(Integer trialPeriodDays, Integer trialPeriodHours, boolean trialPeriodPaid) {
        this.trialPeriodDays = trialPeriodDays;
        this.trialPeriodHours = trialPeriodHours;
        this.trialPeriodPaid = trialPeriodPaid;
    }

    // ---- Tier 2: locks only once PUBLISHED and firstApplicantAt is non-null ----

    /** Terms that matter once a worker has actually engaged with this vacancy. Tier 2 - see class Javadoc (including why {@code autoRefillEnabled} belongs here). */
    public void updateEngagementTerms(LocalDate startDate, boolean autoRefillEnabled, BigDecimal minimumRating) {
        this.startDate = startDate;
        this.autoRefillEnabled = autoRefillEnabled;
        this.minimumRating = minimumRating;
    }

    // ---- Directional once PUBLISHED (bidirectional while DRAFT) - the service compares against the
    // previous persisted value and enforces direction; these are plain setters, not self-validating ----

    /** May only increase once {@code PUBLISHED} (enforced by the service, not here) - see class Javadoc. */
    public void updatePayRate(BigDecimal payRate) {
        this.payRate = payRate;
    }

    /** May only increase, and never below {@code headcountFilled}, once {@code PUBLISHED} (enforced by the service, not here) - see class Javadoc. */
    public void updateHeadcountRequired(int headcountRequired) {
        this.headcountRequired = headcountRequired;
    }

    /** May only be extended to a later date once {@code PUBLISHED} (enforced by the service, not here) - see class Javadoc. */
    public void updateEndDate(LocalDate endDate) {
        this.endDate = endDate;
    }

    // ---- Lifecycle ----

    /**
     * Records that a worker has now joined, gating Tier 2 from here on. {@code VacancyApplicationService.directAssign}
     * is the first real caller, calling this exactly once - the first time this vacancy ever gets an
     * accepted application, never again afterward - see class Javadoc.
     */
    public void markFirstApplicant(Instant firstApplicantAt) {
        this.firstApplicantAt = firstApplicantAt;
    }

    // ---- System-maintained counter (vacancy_application activation, V52) ----

    /**
     * Increments the system-maintained {@code headcountFilled} counter - the FIRST code to ever touch
     * this field (see class Javadoc). Unlike every other mutator on this entity (deliberately "dumb
     * setters" that leave ALL rule enforcement to the service, because those rules depend on EXTERNAL
     * context - e.g. "is this vacancy published?" - the entity itself has no way to know), this one
     * self-validates: "never exceed headcountRequired" is a self-contained invariant of this entity's own
     * two fields, not dependent on anything outside it, so there is no external context missing here.
     * {@code VacancyApplicationService.directAssign} is expected to have already verified an open slot
     * exists (under the same pessimistic vacancy-row lock) before calling this - this check is a
     * defense-in-depth backstop against that invariant ever being violated, not the primary guard.
     */
    public void incrementHeadcountFilled() {
        if (headcountFilled >= headcountRequired) {
            throw new IllegalStateException("Cannot increment headcountFilled (" + headcountFilled
                    + ") beyond headcountRequired (" + headcountRequired + ").");
        }
        headcountFilled++;
    }

    /**
     * The counterpart decrement, called by {@code VacancyApplicationService.removeWorker} - see
     * {@link #incrementHeadcountFilled}'s Javadoc for the full reasoning. Never goes below zero.
     */
    public void decrementHeadcountFilled() {
        if (headcountFilled <= 0) {
            throw new IllegalStateException("Cannot decrement headcountFilled below zero.");
        }
        headcountFilled--;
    }

    /**
     * The one Phase 1 state transition: {@code DRAFT -> PUBLISHED}. A plain state-setter, not
     * self-validating - every precondition (the night-shift/transport-safety check, payroll's pay-terms checks and
     * lock, the gross-pay cap) is the service's responsibility, performed BEFORE this is called, same "dumb setter"
     * convention as {@code Company#changeStatus}.
     */
    public void publish(Instant publishedAt) {
        this.status = VacancyStatus.PUBLISHED;
        this.publishedAt = publishedAt;
    }

    /**
     * {@code PUBLISHED -> CANCELLED} (payroll redesign step 2h): an admin cancelled the vacancy for the company. A plain
     * state-setter like {@link #publish}: {@code VacancyCancellationService} checks the status, keeps today when its
     * check-in has opened (the end date moves to the last kept day) and records the Cancellation Compensation first.
     * A cancelled vacancy takes no new workers and is never reopened.
     */
    public void cancel() {
        this.status = VacancyStatus.CANCELLED;
    }

    /**
     * {@code PUBLISHED -> EXPIRED} (2 Jan 2027 hardening, plan §18 BC-5): the vacancy ran to its end date. A plain
     * state-setter like {@link #publish}: {@code VacancyExpiryService} checks that the end date has passed and the last
     * shift's check-out has closed and payroll has settled every booking, and ends the bookings. An expired vacancy takes no new workers and is never edited.
     */
    public void expire() {
        this.status = VacancyStatus.EXPIRED;
    }
}
