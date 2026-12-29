package in.anytimework.atwbackend.payroll.festival.domain;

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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One company festival (payroll redesign step 2f, plan §18 AY; table {@code payroll_festival}, V97): a date, a name, a
 * multiplier and which vacancies it covers. A worker who works it is paid the day plus Festival Pay at its multiplier
 * (decision D: the festival's multiplier is the only source of Festival Pay); a Salary worker is paid it as a day off
 * whether or not they come, like a week-off.
 *
 * <p>The entity keeps its own shape (a name, a multiplier of at least 1, the sites of a {@link FestivalScope#SITE}
 * festival and the vacancies of a {@link FestivalScope#VACANCY} one, nothing for {@link FestivalScope#ALL}); the
 * service checks everything that needs other data: the date is tomorrow or later, the addresses and vacancies belong to
 * the company, no vacancy is covered twice on one date, and the multiplier fits the vacancies' Festival Pay limits.</p>
 */
@Getter
@Entity
@Table(name = "payroll_festival")
public class PayrollFestival extends BaseEntity {

    /** The longest name ({@code payroll_festival.name}, VARCHAR(80)). */
    public static final int NAME_MAX_LENGTH = 80;

    /** The most decimals a multiplier keeps ({@code payroll_festival.multiplier}, NUMERIC(6, 4)). */
    public static final int MULTIPLIER_SCALE = 4;

    /** The largest multiplier NUMERIC(6, 4) holds. */
    public static final BigDecimal MULTIPLIER_MAX = new BigDecimal("99.9999");

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "festival_date", nullable = false)
    private LocalDate festivalDate;

    @Column(name = "name", nullable = false, length = NAME_MAX_LENGTH)
    private String name;

    @Column(name = "multiplier", nullable = false, precision = 6, scale = MULTIPLIER_SCALE)
    private BigDecimal multiplier;

    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 10)
    private FestivalScope scope;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private FestivalStatus status;

    @Column(name = "created_by_admin_id", updatable = false)
    private UUID createdByAdminId;

    @Column(name = "updated_by_admin_id")
    private UUID updatedByAdminId;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by_admin_id")
    private UUID deletedByAdminId;

    /** A SITE festival's company addresses ({@code payroll_festival_site}); empty for the other scopes. */
    @ElementCollection
    @BatchSize(size = 100)
    @CollectionTable(name = "payroll_festival_site", joinColumns = @JoinColumn(name = "festival_id"))
    @Column(name = "company_address_id", nullable = false)
    private Set<UUID> siteIds = new HashSet<>();

    /** A VACANCY festival's vacancies ({@code payroll_festival_vacancy}); empty for the other scopes. */
    @ElementCollection
    @BatchSize(size = 100)
    @CollectionTable(name = "payroll_festival_vacancy", joinColumns = @JoinColumn(name = "festival_id"))
    @Column(name = "vacancy_id", nullable = false)
    private Set<UUID> vacancyIds = new HashSet<>();

    protected PayrollFestival() {
        // required by JPA
    }

    private PayrollFestival(UUID companyId, Details details, UUID adminId) {
        this.companyId = Objects.requireNonNull(companyId, "companyId");
        this.status = FestivalStatus.ACTIVE;
        this.createdByAdminId = adminId;
        this.updatedByAdminId = adminId;
        apply(details);
    }

    /** A new active festival of {@code companyId}, added by {@code adminId} ({@code null} for the system). */
    public static PayrollFestival add(UUID companyId, Details details, UUID adminId) {
        return new PayrollFestival(companyId, details, adminId);
    }

    /**
     * Changes the festival's date, name, multiplier and scope (the service checks it may still change: active, and its
     * date is tomorrow or later).
     *
     * @throws IllegalStateException when the festival is deleted
     */
    public void change(Details details, UUID adminId) {
        requireActive("changed");
        apply(details);
        this.updatedByAdminId = adminId;
    }

    /**
     * Deletes the festival (final): the row stays, with who and when.
     *
     * @throws IllegalStateException when it is already deleted
     */
    public void delete(UUID adminId, Instant at) {
        requireActive("deleted");
        this.status = FestivalStatus.DELETED;
        this.deletedAt = Objects.requireNonNull(at, "at");
        this.deletedByAdminId = adminId;
        this.updatedByAdminId = adminId;
    }

    /** Whether the festival is in the calendar (not deleted). */
    public boolean isActive() {
        return status == FestivalStatus.ACTIVE;
    }

    /**
     * Whether the festival covers a vacancy: every vacancy for ALL, a vacancy at one of its addresses for SITE, one of its
     * vacancies for VACANCY. Says nothing about the status or the date.
     *
     * @param companyAddressId the vacancy's work site
     */
    public boolean covers(UUID vacancyId, UUID companyAddressId) {
        return details().covers(vacancyId, companyAddressId);
    }

    /** The festival's shape now, as a {@link Details} (to compare with a change). */
    public Details details() {
        return new Details(festivalDate, name, multiplier, scope, siteIds, vacancyIds);
    }

    public Set<UUID> getSiteIds() {
        return Collections.unmodifiableSet(siteIds);
    }

    public Set<UUID> getVacancyIds() {
        return Collections.unmodifiableSet(vacancyIds);
    }

    private void apply(Details details) {
        Objects.requireNonNull(details, "details");
        this.festivalDate = details.date();
        this.name = details.name();
        this.multiplier = details.multiplier();
        this.scope = details.scope();
        this.siteIds.clear();
        this.siteIds.addAll(details.siteIds());
        this.vacancyIds.clear();
        this.vacancyIds.addAll(details.vacancyIds());
    }

    private void requireActive(String action) {
        if (!isActive()) {
            throw new IllegalStateException("The festival " + getId() + " is deleted, so it can't be " + action + ".");
        }
    }

    /**
     * A festival's shape: checked here for what needs no other data.
     *
     * @param name       stripped, 1 to {@value #NAME_MAX_LENGTH} characters
     * @param multiplier at least 1, at most {@value #MULTIPLIER_SCALE} decimals and below 100; kept as given
     * @param siteIds    the addresses of a SITE festival (at least one); empty for the other scopes
     * @param vacancyIds the vacancies of a VACANCY festival (at least one); empty for the other scopes
     */
    public record Details(LocalDate date, String name, BigDecimal multiplier, FestivalScope scope, Set<UUID> siteIds,
                          Set<UUID> vacancyIds) {

        public Details {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(multiplier, "multiplier");
            Objects.requireNonNull(scope, "scope");
            siteIds = siteIds == null ? Set.of() : Set.copyOf(siteIds);
            vacancyIds = vacancyIds == null ? Set.of() : Set.copyOf(vacancyIds);
            if (name.isBlank() || !name.equals(name.strip()) || name.length() > NAME_MAX_LENGTH) {
                throw new IllegalArgumentException("A festival's name is 1 to " + NAME_MAX_LENGTH
                        + " characters with no spaces around it, not \"" + name + "\"");
            }
            if (multiplier.compareTo(BigDecimal.ONE) < 0 || multiplier.compareTo(MULTIPLIER_MAX) > 0
                    || Math.max(multiplier.stripTrailingZeros().scale(), 0) > MULTIPLIER_SCALE) {
                throw new IllegalArgumentException("A festival's multiplier is 1 to " + MULTIPLIER_MAX + " with at most "
                        + MULTIPLIER_SCALE + " decimals, not " + multiplier);
            }
            boolean sitesFit = (scope == FestivalScope.SITE) != siteIds.isEmpty();
            boolean vacanciesFit = (scope == FestivalScope.VACANCY) != vacancyIds.isEmpty();
            if (!sitesFit || !vacanciesFit) {
                throw new IllegalArgumentException("A " + scope + " festival lists "
                        + switch (scope) {
                            case ALL -> "no address and no vacancy";
                            case SITE -> "at least one address and no vacancy";
                            case VACANCY -> "at least one vacancy and no address";
                        } + ", not " + siteIds.size() + " address(es) and " + vacancyIds.size() + " vacancy(ies)");
            }
        }

        /** Whether this shape covers a vacancy (see {@link PayrollFestival#covers}). */
        public boolean covers(UUID vacancyId, UUID companyAddressId) {
            return switch (scope) {
                case ALL -> true;
                case SITE -> companyAddressId != null && siteIds.contains(companyAddressId);
                case VACANCY -> vacancyId != null && vacancyIds.contains(vacancyId);
            };
        }
    }
}
