package in.anytimework.atwbackend.devseed;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Plain mutable scratch-pad passed between the dev-seeder phases below, in
 * {@link DevDataSeeder}'s own fixed order. Not a Spring bean - just a holder for the ids each phase
 * creates so the next phase can refer back to them by a short, human-readable key instead of threading
 * a dozen separate UUID parameters through every method signature. Only ever used by {@code @Profile("seed")}
 * dev tooling - never touched by production code.
 */
public class SeedContext {

    /**
     * The seed's "today": read once from the application {@code Clock} (India time) when the run starts, so every
     * phase agrees on the dates. Attendance is seeded up to {@link #yesterday()}, the last day the payroll sweep and
     * the missed-day close-out ever look at.
     */
    public final LocalDate today;

    public final Map<String, UUID> industries = new HashMap<>();
    public final Map<String, UUID> skillCategories = new HashMap<>();
    public final Map<String, UUID> designations = new HashMap<>();
    public UUID stateId;
    public UUID cityId;
    /** Primary seeding actor - records most things. */
    public UUID superAdminId;
    /**
     * A second admin, created purely so attendance/units approval has a genuinely distinct "other
     * eligible admin" to resolve against - see {@code DevSeedAttendance}'s own Javadoc for why this
     * matters: with only ONE admin in the whole database, every manual entry would self-approve
     * immediately (by design - see {@code ManualAttendanceService.recordOne}), making a real,
     * UI-visible pending-approval worklist impossible to seed at all.
     */
    public UUID secondAdminId;

    public final Map<String, UUID> companies = new HashMap<>();
    public final Map<String, UUID> companyAddresses = new HashMap<>();
    public final Map<String, UUID> workers = new HashMap<>();
    public final Map<String, UUID> vacancies = new HashMap<>();
    /** One entry per worker key - the vacancy_application id of that worker's (most recent) assignment. */
    public final Map<String, UUID> assignments = new HashMap<>();
    /** Same keys as {@link #assignments} - the vacancy each assignment belongs to, so attendance seeding can read shift/week-off config. */
    public final Map<String, UUID> assignmentVacancy = new HashMap<>();

    public SeedContext(LocalDate today) {
        this.today = Objects.requireNonNull(today, "today");
    }

    /** The last day attendance is seeded for. Today itself is never seeded: its shifts may still be going on. */
    public LocalDate yesterday() {
        return today.minusDays(1);
    }

    /**
     * The latest working day on or before {@link #yesterday()}. Every seeded vacancy has Sunday off, so this is
     * yesterday, or Saturday when yesterday was a Sunday. The deliberately unfinished items (an entry waiting for
     * approval, units waiting for approval) and Sanjay's only day go here, at the very end of the seeded history.
     */
    public LocalDate lastWorkday() {
        return workdayOnOrBefore(yesterday());
    }

    /** {@code day} itself, or the Saturday before it when {@code day} is a Sunday (the seeded vacancies' week-off). */
    public static LocalDate workdayOnOrBefore(LocalDate day) {
        return day.getDayOfWeek() == DayOfWeek.SUNDAY ? day.minusDays(1) : day;
    }

    /** {@code day} itself, or the Monday after it when {@code day} is a Sunday. */
    public static LocalDate workdayOnOrAfter(LocalDate day) {
        return day.getDayOfWeek() == DayOfWeek.SUNDAY ? day.plusDays(1) : day;
    }
}
