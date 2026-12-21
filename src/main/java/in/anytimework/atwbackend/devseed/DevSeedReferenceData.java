package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.DesignationResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.IndustryResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.SkillCategoryResponse;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.SkillService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.masterdata.domain.Designation;
import in.anytimework.atwbackend.masterdata.domain.DesignationRepository;
import in.anytimework.atwbackend.masterdata.domain.Industry;
import in.anytimework.atwbackend.masterdata.domain.IndustryRepository;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.masterdata.domain.SkillCategory;
import in.anytimework.atwbackend.masterdata.domain.SkillCategoryRepository;
import in.anytimework.atwbackend.masterdata.domain.SkillRepository;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Dev-seed phase 1: platform reference/master data that the real app ships with NO seed rows for
 * (industry, skill_category, designation, minimum_wage_rate all start empty - confirmed by direct
 * inspection of every Flyway migration before writing this). Without at least one minimum_wage_rate
 * row, {@code VacancyService.publish} can never succeed for any vacancy at all, so this phase is a hard
 * prerequisite for every later one. Only active under the {@code seed} profile - see {@link DevDataSeeder}.
 *
 * <p><strong>Find-or-create, not blind create:</strong> a freshly-migrated local database starts with
 * none of this reference data, but a long-lived shared environment (e.g. a Container Apps dev slot
 * seeded onto a database other people already use) can easily already have some of it from ordinary
 * admin use - a real {@code ConflictException} on "a skill category named 'Unskilled' already exists"
 * is exactly how that first surfaced. Every method below looks up by the same natural key its own
 * {@code *Service.create} enforces as unique before creating anything, and reuses the existing row's id
 * when found - mirroring {@link #resolveSuperAdmin}'s existing reuse-if-present pattern. Minimum wage
 * rates and skills are fire-and-forget (nothing in {@link SeedContext} keeps their ids), so those two
 * just skip the create entirely when a matching row already exists.</p>
 */
@Component
public class DevSeedReferenceData {

    private static final Logger log = LoggerFactory.getLogger(DevSeedReferenceData.class);

    private final IndustryService industryService;
    private final IndustryRepository industryRepository;
    private final SkillCategoryService skillCategoryService;
    private final SkillCategoryRepository skillCategoryRepository;
    private final SkillService skillService;
    private final SkillRepository skillRepository;
    private final DesignationService designationService;
    private final DesignationRepository designationRepository;
    private final MinimumWageRateService minimumWageRateService;
    private final MinimumWageRateRepository minimumWageRateRepository;
    private final GeographyLookupService geographyLookup;
    private final AdminUserRepository adminUsers;
    private final PasswordEncoder passwordEncoder;

    public DevSeedReferenceData(IndustryService industryService, IndustryRepository industryRepository,
                                SkillCategoryService skillCategoryService, SkillCategoryRepository skillCategoryRepository,
                                SkillService skillService, SkillRepository skillRepository,
                                DesignationService designationService, DesignationRepository designationRepository,
                                MinimumWageRateService minimumWageRateService, MinimumWageRateRepository minimumWageRateRepository,
                                GeographyLookupService geographyLookup,
                                AdminUserRepository adminUsers, PasswordEncoder passwordEncoder) {
        this.industryService = industryService;
        this.industryRepository = industryRepository;
        this.skillCategoryService = skillCategoryService;
        this.skillCategoryRepository = skillCategoryRepository;
        this.skillService = skillService;
        this.skillRepository = skillRepository;
        this.designationService = designationService;
        this.designationRepository = designationRepository;
        this.minimumWageRateService = minimumWageRateService;
        this.minimumWageRateRepository = minimumWageRateRepository;
        this.geographyLookup = geographyLookup;
        this.adminUsers = adminUsers;
        this.passwordEncoder = passwordEncoder;
    }

    public void seed(SeedContext ctx) {
        resolveSuperAdmin(ctx);
        resolveGeography(ctx);
        seedIndustries(ctx);
        seedSkillCategories(ctx);
        seedDesignations(ctx);
        seedSkills(ctx);
        seedMinimumWageRates(ctx);
        log.info("[dev-seed] Reference data ready: {} industries, {} skill categories, {} designations",
                ctx.industries.size(), ctx.skillCategories.size(), ctx.designations.size());
    }

    /**
     * No migration ever inserts an admin_user row - {@code AdminBootstrapRunner} creates the first
     * super-admin on startup instead, from {@code atw.admin.bootstrap.*} (local profile). Since Spring
     * does not guarantee relative ordering between unordered {@code ApplicationRunner} beans, this does
     * not assume that runner already fired: it reuses any existing super-admin if one is present, and
     * falls back to creating a minimal one itself (same shape AdminBootstrapRunner uses) otherwise -
     * correct and collision-free either way, since AdminBootstrapRunner's own guard is simply
     * "do nothing if admin_user already has any row".
     *
     * <p>A SECOND admin is then resolved the same reuse-if-present way (by username or email) - see
     * {@link SeedContext#secondAdminId}'s own Javadoc for why it must exist at all:
     * {@code ManualAttendanceService}/{@code recordUnitsCompleted} self-approve immediately whenever no
     * OTHER eligible admin exists, so a single-admin database could never show a genuine, still-pending
     * approval in the UI at all. Reusing rather than blindly re-creating matters here for the same
     * reason as the rest of this class: a prior seed attempt that got partway before failing can leave
     * this row already committed (now additionally guarded against by {@link DevDataSeeder#run}'s own
     * transaction boundary, but kept here too in case this method is ever reached outside that).</p>
     */
    private void resolveSuperAdmin(SeedContext ctx) {
        Optional<AdminUser> existing = adminUsers.findAll().stream().filter(AdminUser::isSuperAdmin).findFirst();
        if (existing.isPresent()) {
            ctx.superAdminId = existing.get().getId();
            log.info("[dev-seed] Reusing existing super-admin {}", existing.get().getEmail());
        } else {
            AdminUser fallback = new AdminUser("devseed.superadmin", "devseed.superadmin@anytimework.in",
                    passwordEncoder.encode("ChangeMe@12345"), "Dev Seed Super Admin", null, true, true);
            fallback = adminUsers.save(fallback);
            ctx.superAdminId = fallback.getId();
            log.info("[dev-seed] No existing admin found - created a fallback super-admin ({})", fallback.getEmail());
        }

        Optional<AdminUser> existingSecond = adminUsers.findByUsernameIgnoreCaseOrEmailIgnoreCase(
                "devseed.approver", "devseed.approver@anytimework.in");
        if (existingSecond.isPresent()) {
            ctx.secondAdminId = existingSecond.get().getId();
            log.info("[dev-seed] Reusing existing second admin {}", existingSecond.get().getEmail());
        } else {
            AdminUser second = new AdminUser("devseed.approver", "devseed.approver@anytimework.in",
                    passwordEncoder.encode("ChangeMe@12345"), "Dev Seed Approver Admin", null, true, true);
            second = adminUsers.save(second);
            ctx.secondAdminId = second.getId();
            log.info("[dev-seed] Created second admin '{}' so attendance/units approval has a genuinely distinct approver", second.getEmail());
        }
    }

    /** Anchors every seeded company/address to one real state+city so only one minimum-wage-rate set is needed. */
    private void resolveGeography(SeedContext ctx) {
        List<StateSummary> states = geographyLookup.listStates();
        StateSummary haryana = states.stream().filter(s -> s.name().equalsIgnoreCase("Haryana")).findFirst()
                .orElseGet(() -> states.get(0));
        ctx.stateId = haryana.id();
        ctx.cityId = geographyLookup.listCities(ctx.stateId).stream().findFirst()
                .map(c -> c.id()).orElse(null);
        log.info("[dev-seed] Using state '{}' for every seeded company address", haryana.name());
    }

    private void seedIndustries(SeedContext ctx) {
        ctx.industries.put("facility", findOrCreateIndustry("Facility Management & Security"));
        ctx.industries.put("construction", findOrCreateIndustry("Construction & Infrastructure"));
        ctx.industries.put("manufacturing", findOrCreateIndustry("Manufacturing"));
        ctx.industries.put("logistics", findOrCreateIndustry("Logistics & Warehousing"));
    }

    private UUID findOrCreateIndustry(String name) {
        return industryRepository.findByName(name).map(Industry::getId)
                .orElseGet(() -> {
                    IndustryResponse response = industryService.create(new CreateIndustryRequest(name));
                    return response.id();
                });
    }

    private void seedSkillCategories(SeedContext ctx) {
        ctx.skillCategories.put("unskilled", findOrCreateSkillCategory("Unskilled"));
        ctx.skillCategories.put("semiskilled", findOrCreateSkillCategory("Semi-Skilled"));
        ctx.skillCategories.put("skilled", findOrCreateSkillCategory("Skilled"));
    }

    private UUID findOrCreateSkillCategory(String name) {
        return skillCategoryRepository.findByName(name).map(SkillCategory::getId)
                .orElseGet(() -> {
                    SkillCategoryResponse response = skillCategoryService.create(new CreateSkillCategoryRequest(name));
                    return response.id();
                });
    }

    private void seedDesignations(SeedContext ctx) {
        ctx.designations.put("security_guard", createDesignation(ctx, "Security Guard", "facility", "semiskilled"));
        ctx.designations.put("housekeeping", createDesignation(ctx, "Housekeeping Staff", "facility", "unskilled"));
        ctx.designations.put("mason_labourer", createDesignation(ctx, "Mason Labourer", "construction", "unskilled"));
        ctx.designations.put("site_supervisor", createDesignation(ctx, "Site Supervisor", "construction", "skilled"));
        ctx.designations.put("machine_operator", createDesignation(ctx, "Machine Operator", "manufacturing", "skilled"));
        ctx.designations.put("warehouse_packer", createDesignation(ctx, "Warehouse Packer", "logistics", "unskilled"));
        ctx.designations.put("loader", createDesignation(ctx, "Loader", "logistics", "unskilled"));
        ctx.designations.put("delivery_helper", createDesignation(ctx, "Delivery Helper", "logistics", "unskilled"));
    }

    private UUID createDesignation(SeedContext ctx, String name, String industryKey, String skillCategoryKey) {
        Optional<Designation> existing = designationRepository.findByName(name);
        if (existing.isPresent()) {
            return existing.get().getId();
        }
        UUID industryId = ctx.industries.get(industryKey);
        DesignationResponse response = designationService.create(new CreateDesignationRequest(
                name, Set.of(industryId), industryId, ctx.skillCategories.get(skillCategoryKey)));
        return response.id();
    }

    /** A couple of illustrative skills - optional, just so the Skills screen is not empty in the UI. */
    private void seedSkills(SeedContext ctx) {
        createSkillIfAbsent("CCTV Monitoring", ctx.designations.get("security_guard"));
        createSkillIfAbsent("Access Control", ctx.designations.get("security_guard"));
        createSkillIfAbsent("Brick Laying", ctx.designations.get("mason_labourer"));
        createSkillIfAbsent("Plastering", ctx.designations.get("mason_labourer"));
        createSkillIfAbsent("CNC Operation", ctx.designations.get("machine_operator"));
    }

    private void createSkillIfAbsent(String name, UUID designationId) {
        if (skillRepository.existsByDesignationIdAndName(designationId, name)) {
            return;
        }
        skillService.create(new CreateSkillRequest(name, designationId));
    }

    /**
     * Placeholder statutory figures for UI testing ONLY - not vetted real minimum-wage notifications.
     * effectiveFrom 2026-01-01 matches the date every payroll seed (Payroll Settings, statutory law, Pay
     * Structures) starts from and predates every attendance/payroll date this seeder ever creates
     * (earliest is 2026-09-15). Payroll credits need the minimum wage in force on each credit date.
     */
    private void seedMinimumWageRates(SeedContext ctx) {
        LocalDate effectiveFrom = LocalDate.of(2026, 1, 1);
        createMinimumWageRateIfAbsent(ctx.stateId, ctx.skillCategories.get("unskilled"), new BigDecimal("650.00"), effectiveFrom);
        createMinimumWageRateIfAbsent(ctx.stateId, ctx.skillCategories.get("semiskilled"), new BigDecimal("720.00"), effectiveFrom);
        createMinimumWageRateIfAbsent(ctx.stateId, ctx.skillCategories.get("skilled"), new BigDecimal("900.00"), effectiveFrom);
    }

    private void createMinimumWageRateIfAbsent(UUID stateId, UUID skillCategoryId, BigDecimal minDailyRate, LocalDate effectiveFrom) {
        if (minimumWageRateRepository.existsByStateIdAndSkillCategoryIdAndEffectiveFromAndStatus(
                stateId, skillCategoryId, effectiveFrom, ActiveStatus.ACTIVE)) {
            return;
        }
        minimumWageRateService.create(new CreateMinimumWageRateRequest(stateId, skillCategoryId, minDailyRate, effectiveFrom));
    }
}
