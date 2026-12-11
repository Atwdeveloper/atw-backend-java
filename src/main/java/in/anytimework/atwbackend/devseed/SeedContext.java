package in.anytimework.atwbackend.devseed;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Plain mutable scratch-pad passed between the dev-seeder phases below, in
 * {@link DevDataSeeder}'s own fixed order. Not a Spring bean - just a holder for the ids each phase
 * creates so the next phase can refer back to them by a short, human-readable key instead of threading
 * a dozen separate UUID parameters through every method signature. Only ever used by {@code @Profile("seed")}
 * dev tooling - never touched by production code.
 */
public class SeedContext {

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
}
