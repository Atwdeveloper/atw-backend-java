package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.CreditPublications;
import in.anytimework.atwbackend.company.application.CompanyAddressInput;
import in.anytimework.atwbackend.company.application.CompanyService;
import in.anytimework.atwbackend.company.application.CompanyView;
import in.anytimework.atwbackend.company.application.CreateCompanyCommand;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.StatutoryAge;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureSettingsReader;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.vacancy.application.CreateVacancyCommand;
import in.anytimework.atwbackend.vacancy.application.UpdateVacancyCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.application.VacancyService;
import in.anytimework.atwbackend.vacancy.application.VacancyView;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerResponse;
import in.anytimework.atwbackend.worker.application.WorkerService;
import in.anytimework.atwbackend.worker.domain.Gender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;

/**
 * Builds and removes the data the payroll credit integration tests need (payroll redesign step 1f, design 20.6).
 *
 * <p><b>What it creates, and how.</b> Everything goes through the real services an admin would use, so the tests
 * exercise the same code paths as production: a company ({@link CompanyService}), a worker ({@link WorkerService}),
 * a vacancy that is created, published (which locks its pay terms) and has the worker directly assigned
 * ({@link VacancyService}, {@link VacancyApplicationService}). Only the parts that a real service always stamps with
 * "today" are then moved back in time with plain SQL ({@link JdbcTemplate}): the vacancy's start and end dates, the
 * day its pay terms start ({@code vacancy_pay_structure.effective_from}) and the day the worker joined
 * ({@code vacancy_application.responded_at}). That lets every test use the same fixed, fully past month - October 2026
 * (31 days; Sundays are the 4th, 11th, 18th and 25th) - so no assertion depends on the day the suite runs. Attendance
 * rows, and the decisions about them a test needs ({@code attendance_approval}), are inserted directly too: the
 * punch-in and approval flows (face match, GPS, who may approve) are not what these tests are about.</p>
 *
 * <p><b>Master data</b> (an admin user, an industry, a skill category, a designation, a minimum wage of
 * {@value #MIN_DAILY_WAGE_TEXT} a day for that skill category, and one company) is created once per test class by
 * {@link #createMasterData()} and removed by {@link #deleteMasterData()}. Each test creates its own worker and
 * vacancies, which {@link #cleanUp()} deletes afterwards, children first.</p>
 *
 * <p><b>Why the tests commit instead of rolling back.</b> The payroll sweep runs every day in its own transaction,
 * and the concurrency tests run two threads; a test-managed rollback would hide exactly what is being tested. So the
 * tests are NOT {@code @Transactional}: they commit to the shared local {@code atw_test} database and delete their own
 * rows afterwards. (Deviation from the charter's Testcontainers preference, as design 20.6 records: the suite already
 * runs against the local Postgres test database.)</p>
 *
 * <p>Not a Spring bean: each test class builds one from its {@link ApplicationContext}, so the test classes keep the
 * plain {@code @SpringBootTest} configuration and share the cached application context with the rest of the suite.</p>
 *
 * <p><b>Corrections</b> (payroll redesign step 2a-1, plan §18 AS): {@link #correctionApproval} inserts the approved
 * decision a correction is posted under, {@link #request} and {@link #worked} build a day's (corrected) facts, and the
 * readers after {@link #credits} read a correction back: its credit row, its ARREARS and CORRECTION lines, its header
 * and its snapshot. {@link #cleanUp()} deletes corrections before the credits they point at, and their headers before
 * the attendance decisions the headers point at (both links are ON DELETE RESTRICT).</p>
 *
 * <p>Public, unlike the test classes, only because {@code payroll.credit.application.CreditReplayIntegrationTest} lives
 * next to the package-private engine classes it re-runs and builds its credits with this fixture. The members it uses
 * are public; the rest stay package-private.</p>
 */
public final class CreditTestFixture {

    private static final Logger log = LoggerFactory.getLogger(CreditTestFixture.class);

    /** India Standard Time: the application clock's zone (ClockConfig). Every payroll "date" is an IST date. */
    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    public static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
    public static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);
    /** Every vacancy here runs 09:00-18:00 with an unpaid one-hour lunch: 8 paid hours, Sunday off. */
    public static final LocalTime SHIFT_START = LocalTime.of(9, 0);
    public static final LocalTime SHIFT_END = LocalTime.of(18, 0);
    public static final int LUNCH_MINUTES = 60;
    public static final BigDecimal PAID_HOURS = new BigDecimal("8");
    static final String MIN_DAILY_WAGE_TEXT = "300.00";
    /**
     * The minimum daily wage for the test skill category. Low enough that a 20,000 salary never needs a top-up
     * (20,000 / 31 = 645.16 a day), high enough that a 9,000 salary does in a 31-day month (9,000 / 31 = 290.32),
     * while 9,000 still passes the publish check (26 days x 300 = 7,800).
     */
    static final BigDecimal MIN_DAILY_WAGE = new BigDecimal(MIN_DAILY_WAGE_TEXT);
    /** Every test worker has a date of birth (no MISSING_DOB anomaly) and is far from the age-58 EPS rule. */
    static final LocalDate WORKER_DATE_OF_BIRTH = LocalDate.of(1990, 5, 15);
    static final BigDecimal CENT = new BigDecimal("0.01");
    /** The reason every rejected decision here carries (the database requires one). */
    private static final String REJECT_REASON = "Not agreed with the company";

    /** The {@code payroll_credit} columns {@link #CREDIT_ROW} reads. */
    private static final String CREDIT_COLUMNS = "id, credit_date, credit_type, status, trial, attendance_id, "
            + "gross_amount, worker_statutory_total, company_statutory_total, fund_total, total_deductions_applied, "
            + "net_amount, min_wage_top_up, overtime_minutes, payroll_month, vacancy_type, release_kind, released_at";

    private static final RowMapper<CreditRow> CREDIT_ROW = (rs, rowNum) -> new CreditRow(
            rs.getObject("id", UUID.class), rs.getObject("credit_date", LocalDate.class),
            rs.getString("credit_type"), rs.getString("status"), rs.getBoolean("trial"),
            rs.getObject("attendance_id", UUID.class), rs.getBigDecimal("gross_amount"),
            rs.getBigDecimal("worker_statutory_total"), rs.getBigDecimal("company_statutory_total"),
            rs.getBigDecimal("fund_total"), rs.getBigDecimal("total_deductions_applied"),
            rs.getBigDecimal("net_amount"), rs.getBigDecimal("min_wage_top_up"),
            rs.getObject("overtime_minutes", Integer.class), rs.getObject("payroll_month", LocalDate.class),
            rs.getString("vacancy_type"), rs.getString("release_kind"),
            rs.getObject("released_at", OffsetDateTime.class));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate readOnly;
    private final AdminUserRepository adminUsers;
    private final PasswordEncoder passwordEncoder;
    private final IndustryService industryService;
    private final SkillCategoryService skillCategoryService;
    private final DesignationService designationService;
    private final MinimumWageRateRepository minimumWageRateRepository;
    private final GeographyLookupService geography;
    private final CompanyService companyService;
    private final WorkerService workerService;
    private final VacancyService vacancyService;
    private final VacancyApplicationService applications;
    private final WorkerDeductionRepository deductions;
    private final PayRulesReader payRules;
    private final PayStructureSettingsReader engineSettings;
    private final PayrollSettingReader settingReader;

    private UUID adminId;
    /** The second admin, created on first use ({@link #approverId()}). */
    private UUID approverId;
    private UUID industryId;
    private UUID skillCategoryId;
    private UUID designationId;
    private UUID stateId;
    private UUID cityId;
    private Company primaryCompany;
    private final List<UUID> companyIds = new ArrayList<>();

    /** What the current test created; {@link #cleanUp()} deletes it and forgets it. */
    private final Set<UUID> workerIds = new LinkedHashSet<>();
    private final Set<UUID> vacancyIds = new LinkedHashSet<>();

    public CreditTestFixture(ApplicationContext context) {
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.readOnly = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        this.readOnly.setReadOnly(true);
        this.adminUsers = context.getBean(AdminUserRepository.class);
        this.passwordEncoder = context.getBean(PasswordEncoder.class);
        this.industryService = context.getBean(IndustryService.class);
        this.skillCategoryService = context.getBean(SkillCategoryService.class);
        this.designationService = context.getBean(DesignationService.class);
        this.minimumWageRateRepository = context.getBean(MinimumWageRateRepository.class);
        this.geography = context.getBean(GeographyLookupService.class);
        this.companyService = context.getBean(CompanyService.class);
        this.workerService = context.getBean(WorkerService.class);
        this.vacancyService = context.getBean(VacancyService.class);
        this.applications = context.getBean(VacancyApplicationService.class);
        this.deductions = context.getBean(WorkerDeductionRepository.class);
        this.payRules = context.getBean(PayRulesReader.class);
        this.engineSettings = context.getBean(PayStructureSettingsReader.class);
        this.settingReader = context.getBean(PayrollSettingReader.class);
    }

    // ================================================================================================ the records

    /** A company and the address its vacancies are at. */
    public record Company(UUID id, UUID addressId) {
    }

    /** One worker's assignment to one vacancy, with what the payroll engine needs to recompute its credits. */
    public record Assignment(UUID applicationId, UUID vacancyId, UUID workerId, UUID companyId, UUID companyAddressId,
                             UUID designationId, VacancyType type, BigDecimal payRate, LocalDate start,
                             LocalDate end) {

        /** The Pay Structure type of the vacancy (the two enums share their names). */
        public PayStructureType payType() {
            return PayStructureType.valueOf(type.name());
        }
    }

    /**
     * One saved {@code payroll_credit} row, read back with plain SQL (6-decimal amounts, as stored). {@code date} is
     * the day worked; {@code payrollMonth} the 1st of the month it is paid in (plan §18 AJ-17). {@code status} is the
     * money state (HELD, PENDING, RELEASED, FORFEITED); {@code vacancyType} the type the credit was paid under;
     * {@code releaseKind} (AT_ONCE, MONTH_RELEASE, EXIT) and {@code releasedAt} are set only on a RELEASED credit
     * (step 1i).
     */
    public record CreditRow(UUID id, LocalDate date, String type, String status, boolean trial, UUID attendanceId,
                            BigDecimal gross, BigDecimal workerStatutory, BigDecimal companyStatutory, BigDecimal fund,
                            BigDecimal deductions, BigDecimal net, BigDecimal minWageTopUp, Integer overtimeMinutes,
                            LocalDate payrollMonth, String vacancyType, String releaseKind,
                            OffsetDateTime releasedAt) {
    }

    /**
     * A correction credit (step 2a-1, plan §18 AS), read back with plain SQL: the saved row, the original credit it
     * corrects ({@code corrects_credit_id}) and the header it was posted under ({@code payroll_correction_id}).
     */
    record CorrectionRow(CreditRow credit, UUID correctsCreditId, UUID payrollCorrectionId) {
    }

    /**
     * A correction header ({@code payroll_correction}), read back with plain SQL: why the day was corrected, who asked
     * (the maker) and who approved (the checker), and the fingerprint of the amounts the checker reviewed.
     */
    record CorrectionHeader(UUID id, String source, UUID attendanceApprovalId, UUID vacancyApplicationId,
                            LocalDate creditDate, String reason, UUID requestedByAdminId, UUID approvedByAdminId,
                            boolean selfApproved, String fingerprint) {
    }

    /**
     * One saved earning line ({@code payroll_credit_earning}): a {@code COMPONENT} line of a credit, or an
     * {@code ARREARS} line of a correction (its difference on one pay component). Enum columns as their stored names.
     */
    record EarningLine(UUID componentId, boolean extraPayPart, String lineKind, String section, boolean insidePayRate,
                       String goesTo, BigDecimal amount) {
    }

    /**
     * One saved statutory line ({@code payroll_credit_statutory}): {@code CALCULATED} on a credit,
     * {@code CORRECTION} on a correction (its difference on one statutory row, either sign). {@code capped} when the
     * line's rate row has a monthly wage ceiling (Employee PF).
     */
    record StatutoryLine(UUID componentId, UUID rateId, String paidBy, BigDecimal base, BigDecimal amount, String note,
                         String lineKind, boolean capped) {
    }

    /**
     * How many rows an assignment (and its worker) has in every payroll table a correction could write to, and the
     * worker's running totals: equal before and after a call that must write nothing (a preview, a refused correction).
     */
    record WrittenRows(int credits, int earningLines, int statutoryLines, int deductionLines, int anomalies,
                       int correctionHeaders, int runningTotalRows, BigDecimal runningTotalAmount) {
    }

    /**
     * A Salary assignment's exit marker ({@code payroll_exit_release}), read back with plain SQL: {@code exitKind}
     * ENDED (every day; {@code releasedThrough} empty) or VACANCY_END_DATE (days up to {@code releasedThrough}).
     */
    record ExitMarker(String exitKind, LocalDate releasedThrough) {
    }

    /**
     * The four money totals a credit stores, added up the way the credit writer adds them: gross = every earning line,
     * fund = the lines sent to a fund, worker / company statutory = the statutory rows each side pays.
     */
    record LineSums(BigDecimal gross, BigDecimal fund, BigDecimal workerStatutory, BigDecimal companyStatutory) {

        /** The totals of one engine result (a "preview" the tests compare saved credits with). */
        static LineSums of(PayResult result) {
            BigDecimal gross = BigDecimal.ZERO;
            BigDecimal fund = BigDecimal.ZERO;
            for (PayResult.Line line : result.lines()) {
                gross = gross.add(line.amount());
                if (line.goesTo() == PayDestination.FUND) {
                    fund = fund.add(line.amount());
                }
            }
            BigDecimal worker = BigDecimal.ZERO;
            BigDecimal company = BigDecimal.ZERO;
            for (PayResult.StatutoryRow row : result.statutoryRows()) {
                if (row.paidBy() == PaidBy.WORKER) {
                    worker = worker.add(row.amount());
                } else {
                    company = company.add(row.amount());
                }
            }
            return new LineSums(gross, fund, worker, company);
        }

        /** The same four totals added up over saved credits. */
        static LineSums ofCredits(List<CreditRow> credits) {
            return new LineSums(sum(credits, CreditRow::gross), sum(credits, CreditRow::fund),
                    sum(credits, CreditRow::workerStatutory), sum(credits, CreditRow::companyStatutory));
        }
    }

    // ============================================================================================= master data

    /**
     * Creates the data every test of a class shares. A fresh skill category gets its own minimum wage
     * ({@link #MIN_DAILY_WAGE} from 2020), so no other test's rates can change what these tests expect; its designation
     * has no statutory switch rows, so EPF, ESIC and Gratuity all apply ("no row = On").
     */
    public void createMasterData() {
        adminId = adminUsers.save(new AdminUser("credit-it-" + unique(), "credit-it-" + unique() + "@example.com",
                passwordEncoder.encode("Whatever@123"), "Credit IT Actor", null, true, false)).getId();
        industryId = industryService.create(new CreateIndustryRequest("Credit IT Industry " + unique())).id();
        skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Credit IT Category " + unique()))
                .id();
        designationId = designationService.create(new CreateDesignationRequest("Credit IT Designation " + unique(),
                Set.of(industryId), industryId, skillCategoryId)).id();
        var state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty())
                .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
        stateId = state.id();
        cityId = geography.listCities(stateId).get(0).id();
        minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateId, skillCategoryId, MIN_DAILY_WAGE,
                LocalDate.of(2020, 1, 1)));
        primaryCompany = newCompany();
    }

    /** The company created with the master data. */
    public Company company() {
        return primaryCompany;
    }

    /** The admin user created with the master data (deductions and removals need one). */
    public UUID adminId() {
        return adminId;
    }

    /**
     * A second admin: the checker who approves a correction the test admin ({@link #adminId()}) asked for (plan §18 AS:
     * maker and checker are recorded on the correction's header). Created on first use, so test classes that never
     * correct a day don't make one; {@link #deleteMasterData()} deletes it.
     */
    UUID approverId() {
        if (approverId == null) {
            approverId = adminUsers.save(new AdminUser("credit-it-checker-" + unique(),
                    "credit-it-checker-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                    "Credit IT Checker", null, true, false)).getId();
        }
        return approverId;
    }

    /** Another active company in the same state (a worker can work for two companies in one month). */
    public Company newCompany() {
        CompanyView company = companyService.create(new CreateCompanyCommand("Credit IT Co " + unique(), industryId,
                null, null, List.of(new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Credit IT Street", null, stateId, cityId, "302001")), "Owner " + unique(),
                "owner-" + unique() + "@example.com", null));
        companyIds.add(company.id());
        companyService.updateStatus(company.id(), CompanyStatus.ACTIVE, "Payroll credit integration test company");
        return new Company(company.id(), company.addresses().get(0).id());
    }

    /**
     * A new ACTIVE worker with the test designation. Created without Aadhaar e-KYC, then activated directly with the
     * method the KYC listener calls ({@link WorkerService#activateAfterKycVerified}) - the KYC flow is not under test.
     */
    public UUID newWorker() {
        WorkerResponse worker = workerService.create(new CreateWorkerRequest("Credit IT", null, "Worker " + unique(),
                null, Gender.MALE, WORKER_DATE_OF_BIRTH, uniqueMobile(), null, null, null, Set.of(designationId),
                designationId, Set.of(), null));
        workerIds.add(worker.id());
        workerService.activateAfterKycVerified(worker.id());
        return worker.id();
    }

    // =============================================================================================== vacancies

    /**
     * Creates, publishes and fills a one-worker vacancy for {@code workerId}, then moves it to [{@code start},
     * {@code end}]: the vacancy dates, its pay terms period and the day the worker joined (midnight IST on
     * {@code start}). The vacancy is created with future dates first, as an admin would, and moved afterwards.
     */
    public Assignment assign(UUID workerId, Company company, VacancyType type, BigDecimal payRate, LocalDate start,
                             LocalDate end, boolean overtimeAllowed, Integer trialPeriodDays, Integer trialPeriodHours,
                             boolean trialPeriodPaid) {
        LocalDate today = LocalDate.now(IST);
        VacancyView draft = vacancyService.create(new CreateVacancyCommand(company.id(), company.addressId(),
                designationId, type, 1, payRate, today.plusDays(7), today.plusDays(37), SHIFT_START, SHIFT_END,
                LUNCH_MINUTES, false, false, List.of(DayOfWeek.SUNDAY.name()), overtimeAllowed,
                List.of(), false, trialPeriodDays, trialPeriodHours, trialPeriodPaid, false, null));
        vacancyIds.add(draft.id());
        vacancyService.publish(draft.id());
        UUID applicationId = applications.directAssign(draft.id(), workerId, adminId).id();

        jdbc.update("UPDATE vacancy SET start_date = ?, end_date = ? WHERE id = ?", start, end, draft.id());
        jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? WHERE vacancy_id = ?", start, draft.id());
        jdbc.update("UPDATE vacancy_application SET responded_at = ? WHERE id = ?", startOfDay(start), applicationId);
        return new Assignment(applicationId, draft.id(), workerId, company.id(), company.addressId(), designationId,
                type, payRate, start, end);
    }

    /**
     * Moves the vacancy's end date later through the real update (every other field sent back unchanged). The update
     * runs on today's clock, so it refuses a vacancy whose end date has passed (plan §18 BC-1).
     */
    void extendVacancy(UUID vacancyId, LocalDate newEndDate) {
        VacancyView v = vacancyService.get(vacancyId);
        vacancyService.update(vacancyId, new UpdateVacancyCommand(v.designationId(), v.companyAddressId(),
                v.vacancyType(), v.shiftStartTime(), v.shiftEndTime(), v.lunchDurationMinutes(), v.lunchPaid(),
                v.foodProvided(), v.weekOffDays().stream().map(DayOfWeek::name).toList(), v.overtimeAllowed(), v.payValues(), v.transportSafetyConfirmed(), v.startDate(), v.trialPeriodDays(),
                v.trialPeriodHours(), v.trialPeriodPaid(), v.autoRefillEnabled(), v.minimumRating(), v.payRate(),
                v.headcountRequired(), newEndDate));
    }

    /** Moves an ended assignment's end to {@code time} IST on {@code date} (a real removal is stamped "now"). */
    void backdateAssignmentEnd(UUID applicationId, LocalDate date, LocalTime time) {
        jdbc.update("UPDATE vacancy_application SET assignment_ended_at = ? WHERE id = ?", at(date, time),
                applicationId);
    }

    /** When payroll finished with the assignment ({@code payroll_settled_at}); {@code null} while it is not settled. */
    OffsetDateTime payrollSettledAt(UUID applicationId) {
        return jdbc.queryForObject("SELECT payroll_settled_at FROM vacancy_application WHERE id = ?",
                OffsetDateTime.class, applicationId);
    }

    // ============================================================================================== attendance

    /**
     * A PRESENT day with a check-in and a check-out (IST) and no decision about it (no {@code attendance_approval} row:
     * see {@link #pendingDecision} and the methods after it). Returns the attendance row id.
     */
    public UUID present(Assignment a, LocalDate date, LocalTime checkIn, LocalTime checkOut, Integer overtimeMinutes) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_out_at, overtime_minutes) "
                        + "VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, ?, ?)",
                id, a.applicationId(), date, at(date, checkIn), at(date, checkOut),
                new SqlParameterValue(Types.INTEGER, overtimeMinutes));
        return id;
    }

    /** A full 09:00-18:00 PRESENT day on every day from {@code from} to {@code to} except Sundays (the week-off). */
    void presentEveryWorkingDay(Assignment a, LocalDate from, LocalDate to) {
        List<Object[]> rows = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                rows.add(new Object[]{UUID.randomUUID(), a.applicationId(), d, at(d, SHIFT_START), at(d, SHIFT_END)});
            }
        }
        jdbc.batchUpdate("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                + "check_in_at, check_out_at) "
                + "VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, ?)", rows);
    }

    /** An absence row ({@code ABSENT_EXCUSED} or {@code ABSENT_UNEXCUSED}), no check-in. */
    UUID absent(Assignment a, LocalDate date, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method) "
                        + "VALUES (?, ?, ?, ?, ?)",
                id, a.applicationId(), date, status, "ABSENT_UNEXCUSED".equals(status) ? "SYSTEM_DERIVED" : "MANUAL");
        return id;
    }

    /**
     * An Earned Leave day: an applied leave that was approved and covered by EL (the leave application's
     * {@code el_applied} flag), recorded on the attendance as {@code ABSENT_EXCUSED}.
     */
    void elLeaveDay(Assignment a, LocalDate date) {
        jdbc.update("INSERT INTO leave_application (id, vacancy_application_id, leave_date, applied_at, status, "
                        + "el_applied) VALUES (?, ?, ?, ?, 'SILENTLY_APPROVED', TRUE)",
                UUID.randomUUID(), a.applicationId(), date, startOfDay(date.minusDays(3)));
        absent(a, date, "ABSENT_EXCUSED");
    }

    // =============================================================================================== decisions

    /*
     * A day's decisions (step 1h-2, plan 18 AL-2) are attendance_approval rows, one per decision, inserted directly
     * as attendance would have saved them: who may approve is not what these tests are about. "Current" means not
     * superseded; a day has at most one current decision per subject (a unique index). Asked and decided "now", by
     * the test admin. These methods cover the shapes the database allows (V78's checks): a decision with no numbers,
     * and an overtime decision with its minutes.
     */

    /**
     * A waiting decision with no numbers: {@code subject} is FORGOTTEN_CHECKOUT, LATE_ARRIVAL, NORMAL_DAY or
     * WEEK_OFF_WORK. Returns the decision's id.
     */
    UUID pendingDecision(UUID attendanceId, String subject) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at) "
                + "VALUES (?, ?, ?, 'PENDING', now())", id, attendanceId, subject);
        return id;
    }

    /**
     * A decided decision with no numbers (the subjects of {@link #pendingDecision}): approved, or rejected with a
     * reason (a forgotten check-out can't be rejected: the database refuses it). Returns the decision's id.
     */
    UUID decidedDecision(UUID attendanceId, String subject, boolean approved) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                        + "decided_by_admin_id, decided_at, reject_reason) VALUES (?, ?, ?, ?, now(), ?, now(), ?)",
                id, attendanceId, subject, approved ? "APPROVED" : "REJECTED", adminId,
                new SqlParameterValue(Types.VARCHAR, approved ? null : REJECT_REASON));
        return id;
    }

    /**
     * A decided overtime decision on {@code requestedMinutes}: approved for {@code approvedMinutes} (1 to the requested
     * minutes), or rejected with a reason when {@code approvedMinutes} is {@code null}. Returns the decision's id.
     */
    UUID overtimeDecision(UUID attendanceId, int requestedMinutes, Integer approvedMinutes) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                        + "requested_minutes, approved_minutes, decided_by_admin_id, decided_at, reject_reason) "
                        + "VALUES (?, ?, 'OVERTIME', ?, now(), ?, ?, ?, now(), ?)",
                id, attendanceId, approvedMinutes == null ? "REJECTED" : "APPROVED", requestedMinutes,
                new SqlParameterValue(Types.INTEGER, approvedMinutes), adminId,
                new SqlParameterValue(Types.VARCHAR, approvedMinutes == null ? REJECT_REASON : null));
        return id;
    }

    /** Approves a waiting decision as recorded (an overtime or units decision in full), by the test admin. */
    void approve(UUID decisionId) {
        int updated = jdbc.update("UPDATE attendance_approval SET status = 'APPROVED', "
                + "approved_minutes = requested_minutes, approved_units = requested_units, decided_by_admin_id = ?, "
                + "decided_at = now(), updated_at = now() WHERE id = ? AND status = 'PENDING'", adminId, decisionId);
        if (updated != 1) {
            throw new IllegalStateException("No waiting decision " + decisionId);
        }
    }

    /**
     * Replaces a decision, as attendance does when the day changes: it stops being current, and a waiting one is
     * cancelled. Call it before saving the new current decision of the same subject (the unique index).
     */
    void supersede(UUID decisionId) {
        jdbc.update("UPDATE attendance_approval SET status = CASE WHEN status = 'PENDING' THEN 'CANCELLED' "
                + "ELSE status END, decided_at = COALESCE(decided_at, now()), superseded_at = now(), "
                + "updated_at = now() WHERE id = ?", decisionId);
    }

    /**
     * A new approved decision on the day's attendance row for a correction to be posted under (step 2a-1): a correction
     * header names the attendance decision that approved it, one header per decision, which is what makes posting it
     * twice harmless. Step 2a-2 gives attendance its own correction requests; until then any decided row will do, and
     * NORMAL_DAY is used because it carries no numbers (a MANUAL_ENTRY decision needs the entered times, V78's checks).
     * The day's current NORMAL_DAY decision is superseded first, as {@link #supersede} does (one current decision per
     * day and subject), so a day can be corrected again and again, each time under a decision of its own. Decided now
     * by the test admin. Returns the decision's id.
     */
    UUID correctionApproval(UUID attendanceId) {
        jdbc.update("UPDATE attendance_approval SET status = CASE WHEN status = 'PENDING' THEN 'CANCELLED' "
                + "ELSE status END, decided_at = COALESCE(decided_at, now()), superseded_at = now(), "
                + "updated_at = now() WHERE attendance_id = ? AND subject = 'NORMAL_DAY' AND superseded_at IS NULL",
                attendanceId);
        return decidedDecision(attendanceId, "NORMAL_DAY", true);
    }

    // ============================================================================================== deductions

    /**
     * A recurring deduction (a type that needs no approval, so it is active at once) of {@code amount} a worked day on
     * the assignment, starting the day before the assignment started. Saved straight through the repository: the
     * service refuses a start before today (plan §18 AX), and these assignments run on past dates.
     */
    public UUID recurringDeduction(Assignment a, BigDecimal amount) {
        UUID typeId = jdbc.queryForObject("SELECT id FROM deduction_type WHERE needs_approval = FALSE "
                + "AND status = 'ACTIVE' ORDER BY display_order LIMIT 1", UUID.class);
        LocalDate from = a.start().minusDays(1);
        UUID id = deductions.save(new WorkerDeduction(a.companyId(), a.workerId(), a.applicationId(), typeId, false,
                amount, true, from, null, adminId, "Payroll credit integration test")).getId();
        jdbc.update("UPDATE worker_deduction SET created_at = ? WHERE id = ?", startOfDay(from), id);
        return id;
    }

    /**
     * A one-time deduction (a type that needs no approval) of {@code amount} on the assignment, from {@code from};
     * saved straight through the repository, like {@link #recurringDeduction}.
     */
    public UUID oneTimeDeduction(Assignment a, BigDecimal amount, LocalDate from) {
        UUID typeId = jdbc.queryForObject("SELECT id FROM deduction_type WHERE needs_approval = FALSE "
                + "AND status = 'ACTIVE' ORDER BY display_order LIMIT 1", UUID.class);
        UUID id = deductions.save(new WorkerDeduction(a.companyId(), a.workerId(), a.applicationId(), typeId, false,
                amount, false, from, null, adminId, "Payroll credit integration test")).getId();
        jdbc.update("UPDATE worker_deduction SET created_at = ? WHERE id = ?", startOfDay(from), id);
        return id;
    }

    // ================================================================================================= reading

    /** The assignment's credits, oldest day first (and by type within a day). */
    public List<CreditRow> credits(UUID applicationId) {
        return jdbc.query("SELECT " + CREDIT_COLUMNS + " FROM payroll_credit WHERE vacancy_application_id = ? "
                + "ORDER BY credit_date, credit_type", CREDIT_ROW, applicationId);
    }

    /** One credit (an original or a correction), by id. */
    CreditRow credit(UUID creditId) {
        return jdbc.queryForObject("SELECT " + CREDIT_COLUMNS + " FROM payroll_credit WHERE id = ?", CREDIT_ROW,
                creditId);
    }

    /** The assignment's correction credits (step 2a-1), oldest first, each with its two links. */
    List<CorrectionRow> corrections(UUID applicationId) {
        return jdbc.query("SELECT " + CREDIT_COLUMNS + ", corrects_credit_id, payroll_correction_id "
                        + "FROM payroll_credit WHERE vacancy_application_id = ? AND credit_type = 'CORRECTION' "
                        + "ORDER BY created_at, id",
                (rs, rowNum) -> new CorrectionRow(CREDIT_ROW.mapRow(rs, rowNum),
                        rs.getObject("corrects_credit_id", UUID.class),
                        rs.getObject("payroll_correction_id", UUID.class)), applicationId);
    }

    /** The header posted under one attendance decision (at most one: the decision is its idempotency key). */
    Optional<CorrectionHeader> correctionHeader(UUID attendanceApprovalId) {
        return jdbc.query("SELECT id, source, attendance_approval_id, vacancy_application_id, credit_date, reason, "
                        + "requested_by_admin_id, approved_by_admin_id, self_approved, fingerprint "
                        + "FROM payroll_correction WHERE attendance_approval_id = ?",
                (rs, rowNum) -> new CorrectionHeader(rs.getObject("id", UUID.class), rs.getString("source"),
                        rs.getObject("attendance_approval_id", UUID.class),
                        rs.getObject("vacancy_application_id", UUID.class),
                        rs.getObject("credit_date", LocalDate.class), rs.getString("reason"),
                        rs.getObject("requested_by_admin_id", UUID.class),
                        rs.getObject("approved_by_admin_id", UUID.class), rs.getBoolean("self_approved"),
                        rs.getString("fingerprint")), attendanceApprovalId)
                .stream().findFirst();
    }

    /** A credit's earning lines, by pay component and Extra Pay part. */
    List<EarningLine> earningLines(UUID creditId) {
        return jdbc.query("SELECT pay_component_id, extra_pay_part, line_kind, section, inside_pay_rate, goes_to, "
                        + "amount FROM payroll_credit_earning WHERE payroll_credit_id = ? "
                        + "ORDER BY pay_component_id, extra_pay_part",
                (rs, rowNum) -> new EarningLine(rs.getObject("pay_component_id", UUID.class),
                        rs.getBoolean("extra_pay_part"), rs.getString("line_kind"), rs.getString("section"),
                        rs.getBoolean("inside_pay_rate"), rs.getString("goes_to"), rs.getBigDecimal("amount")),
                creditId);
    }

    /** A credit's statutory lines, by statutory component, each marked when its rate row has a wage ceiling. */
    List<StatutoryLine> statutoryLines(UUID creditId) {
        return jdbc.query("SELECT s.statutory_component_id, s.statutory_component_rate_id, s.paid_by, s.base_amount, "
                        + "s.amount, s.note, s.line_kind, r.wage_ceiling IS NOT NULL AS capped "
                        + "FROM payroll_credit_statutory s "
                        + "JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id "
                        + "WHERE s.payroll_credit_id = ? ORDER BY s.statutory_component_id",
                (rs, rowNum) -> new StatutoryLine(rs.getObject("statutory_component_id", UUID.class),
                        rs.getObject("statutory_component_rate_id", UUID.class), rs.getString("paid_by"),
                        rs.getBigDecimal("base_amount"), rs.getBigDecimal("amount"), rs.getString("note"),
                        rs.getString("line_kind"), rs.getBoolean("capped")), creditId);
    }

    /** The types of the anomalies raised on one credit, sorted. */
    List<String> anomaliesOn(UUID creditId) {
        return jdbc.queryForList("SELECT anomaly_type FROM payroll_anomaly WHERE payroll_credit_id = ? "
                + "ORDER BY anomaly_type", String.class, creditId);
    }

    /**
     * One value of a credit's saved snapshot ({@code settings_snapshot}, JSON) at {@code path}, as text: for a
     * correction, e.g. {@code snapshotValue(id, "limitedChange", componentId)}. Empty when the path isn't there.
     */
    Optional<String> snapshotValue(UUID creditId, String... path) {
        return Optional.ofNullable(jdbc.queryForObject("SELECT settings_snapshot #>> CAST(? AS text[]) "
                + "FROM payroll_credit WHERE id = ?", String.class, "{" + String.join(",", path) + "}", creditId));
    }

    /** What the assignment and its worker have written so far (see {@link WrittenRows}). */
    WrittenRows writtenRows(Assignment a) {
        String credits = "(SELECT id FROM payroll_credit WHERE vacancy_application_id = ?)";
        return jdbc.queryForObject("SELECT "
                        + "(SELECT count(*) FROM payroll_credit WHERE vacancy_application_id = ?) AS credits, "
                        + "(SELECT count(*) FROM payroll_credit_earning WHERE payroll_credit_id IN " + credits
                        + ") AS earning_lines, "
                        + "(SELECT count(*) FROM payroll_credit_statutory WHERE payroll_credit_id IN " + credits
                        + ") AS statutory_lines, "
                        + "(SELECT count(*) FROM payroll_credit_deduction WHERE payroll_credit_id IN " + credits
                        + ") AS deduction_lines, "
                        + "(SELECT count(*) FROM payroll_anomaly WHERE worker_id = ?) AS anomalies, "
                        + "(SELECT count(*) FROM payroll_correction WHERE vacancy_application_id = ?) AS headers, "
                        + "(SELECT count(*) FROM payroll_running_total WHERE worker_id = ?) AS total_rows, "
                        + "(SELECT COALESCE(SUM(amount_used), 0) FROM payroll_running_total WHERE worker_id = ?) "
                        + "AS total_amount",
                (rs, rowNum) -> new WrittenRows(rs.getInt("credits"), rs.getInt("earning_lines"),
                        rs.getInt("statutory_lines"), rs.getInt("deduction_lines"), rs.getInt("anomalies"),
                        rs.getInt("headers"), rs.getInt("total_rows"),
                        rs.getBigDecimal("total_amount").setScale(6, RoundingMode.HALF_UP)),
                a.applicationId(), a.applicationId(), a.applicationId(), a.applicationId(), a.workerId(),
                a.applicationId(), a.workerId(), a.workerId());
    }

    /** The assignment's exit marker; empty while its worker hasn't left (step 1i, plan §18 AJ-21). */
    Optional<ExitMarker> exitMarker(UUID applicationId) {
        return jdbc.query("SELECT exit_kind, released_through FROM payroll_exit_release "
                        + "WHERE vacancy_application_id = ?",
                (rs, rowNum) -> new ExitMarker(rs.getString("exit_kind"),
                        rs.getObject("released_through", LocalDate.class)), applicationId)
                .stream().findFirst();
    }

    /** The earning lines inside the pay rate (Pay Rate Breakup and Included Benefits) of all the assignment's credits. */
    BigDecimal insidePayRateTotal(UUID applicationId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(e.amount), 0) FROM payroll_credit_earning e "
                + "JOIN payroll_credit c ON c.id = e.payroll_credit_id "
                + "WHERE c.vacancy_application_id = ? AND e.inside_pay_rate", BigDecimal.class, applicationId);
    }

    /** The earning lines inside the pay rate of one credit. */
    BigDecimal insidePayRateOf(UUID creditId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM payroll_credit_earning "
                + "WHERE payroll_credit_id = ? AND inside_pay_rate", BigDecimal.class, creditId);
    }

    /** What the worker's capped statutory rows (those with a wage ceiling: Employee PF) have taken in the month. */
    BigDecimal runningTotalAmount(UUID workerId, LocalDate month) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount_used), 0) FROM payroll_running_total "
                + "WHERE worker_id = ? AND period_month = ?", BigDecimal.class, workerId, month.withDayOfMonth(1));
    }

    /**
     * The statutory lines with a wage ceiling (Employee PF) on the worker's payable (PENDING or RELEASED) credits
     * between the two dates, over every assignment - what the running total must equal.
     */
    BigDecimal cappedStatutoryTotal(UUID workerId, LocalDate from, LocalDate to) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(s.amount), 0) FROM payroll_credit_statutory s "
                + "JOIN payroll_credit c ON c.id = s.payroll_credit_id "
                + "JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id "
                + "WHERE c.worker_id = ? AND c.status IN ('PENDING', 'RELEASED') AND r.wage_ceiling IS NOT NULL "
                + "AND c.credit_date BETWEEN ? AND ?", BigDecimal.class, workerId, from, to);
    }

    /** The most a capped row may take in a month (ceiling x rate / 100), one value per distinct rate row used. */
    List<BigDecimal> monthlyCeilingAmounts(UUID workerId) {
        return jdbc.queryForList("SELECT DISTINCT r.wage_ceiling * r.rate_percent / 100 "
                + "FROM payroll_credit_statutory s JOIN payroll_credit c ON c.id = s.payroll_credit_id "
                + "JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id "
                + "WHERE c.worker_id = ? AND r.wage_ceiling IS NOT NULL", BigDecimal.class, workerId);
    }

    /** How many of the worker's statutory lines the ceiling cut down (the engine notes them "capped: ..."). */
    public int cappedLineCount(UUID workerId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM payroll_credit_statutory s "
                + "JOIN payroll_credit c ON c.id = s.payroll_credit_id "
                + "WHERE c.worker_id = ? AND s.note LIKE 'capped:%'", Integer.class, workerId);
        return count == null ? 0 : count;
    }

    /** The worker's anomalies of one type that point at a credit. */
    int creditAnomalyCount(UUID workerId, String anomalyType) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM payroll_anomaly WHERE worker_id = ? "
                + "AND anomaly_type = ? AND payroll_credit_id IS NOT NULL", Integer.class, workerId, anomalyType);
        return count == null ? 0 : count;
    }

    // ================================================================================================= preview

    /**
     * What the payroll engine says for one credit of the assignment on {@code date}, worked out from the same rules
     * the credit writer reads (the vacancy's locked terms, the statutory law with the designation's switches, the
     * minimum wage and the Payroll Settings on that date) - the "preview" a saved credit must match.
     *
     * <p>Nothing is taken from the month's running totals ({@code alreadyThisMonth} is empty): only right when no
     * capped row has reached its ceiling, which the tests that compare arrange.</p>
     *
     * @param hours         the hours the engine is given ({@code null} for Salary; the paid hours for Daily)
     * @param workedShifts  a Salary month's worked shifts (the other kinds use 1)
     * @param overtimeHours an OVERTIME credit's hours ({@code null} otherwise)
     */
    PayResult preview(Assignment a, CreditKind kind, LocalDate date, BigDecimal hours, int workedShifts,
                      BigDecimal overtimeHours) {
        return preview(a, kind, date, hours, null, workedShifts, overtimeHours, BigDecimal.ONE);
    }

    /**
     * The same preview with a Piece Rate day's {@code units} and a part day's {@code share} of the shift
     * ({@link #share}). A correction (step 2a-1) re-runs the engine on the original credit's saved inputs with only
     * the corrected facts changed, so for a day that was the worker's first credit of the month (nothing taken from the
     * running totals yet) this is exactly the target a correction must reach.
     *
     * @param units the Piece Rate units ({@code null} for the other types)
     * @param share the share of the shift paid, from 0 to 1 (1 for a whole day, and always 1 for OVERTIME)
     */
    PayResult preview(Assignment a, CreditKind kind, LocalDate date, BigDecimal hours, BigDecimal units,
                      int workedShifts, BigDecimal overtimeHours, BigDecimal share) {
        return readOnly.execute(status -> {
            PayRulesReader.LockedTerms terms = payRules.lockedTerms(a.vacancyId(), a.payType(), date)
                    .orElseThrow(() -> new IllegalStateException("No locked pay terms on " + date));
            PayRulesReader.PreparedLaw law = payRules.law(terms.spec(), a.designationId(), date);
            PayRulesReader.MinimumWage wage = payRules.minimumWage(a.designationId(), a.companyId(),
                    a.companyAddressId(), date);
            if (wage.problem() != null) {
                throw new IllegalStateException("No minimum wage: " + wage.problem().message());
            }
            PayStructureSettingsReader.EngineSettings engine = engineSettings.engineSettings(date, null);
            boolean nightShift = settingReader.nightShiftWindow(date)
                    .map(window -> window.overlaps(SHIFT_START, SHIFT_END)).orElse(false);
            PayInput.Credit credit = new PayInput.Credit(kind, a.payRate(), hours, units, date.lengthOfMonth(),
                    workedShifts, wage.rate().minDailyRate(), StatutoryAge.forRules(WORKER_DATE_OF_BIRTH, date),
                    notEligibleCategoryIds(a.workerId(), date), nightShift, Map.of(), overtimeHours, share);
            return PayCalculator.calculate(new PayInput(law.forEngine(), credit, terms.companyValues(), law.law(),
                    engine.settings(), law.structureNotes()));
        });
    }

    /** The statutory categories payroll decided the worker is not eligible for on {@code date} (saved decisions). */
    private Set<UUID> notEligibleCategoryIds(UUID workerId, LocalDate date) {
        return new HashSet<>(jdbc.queryForList("SELECT statutory_category_id FROM statutory_eligibility "
                + "WHERE worker_id = ? AND NOT eligible AND period_start <= ? AND period_end >= ?",
                UUID.class, workerId, date, date));
    }

    /**
     * A worked day of a Daily/Hourly assignment exactly as the sweep would hand it to payroll (no trial, no overtime;
     * its minutes inside the shift with no grace).
     */
    public PayrollIngestionRequest workedDay(Assignment a, LocalDate date, UUID attendanceId, LocalTime checkIn,
                                             LocalTime checkOut) {
        return request(a, false, PayrollIngestionRequest.Trial.NONE, worked(date, attendanceId, checkIn, checkOut));
    }

    /**
     * What attendance sends payroll for one day of the assignment, on its 09:00-18:00 shift with the unpaid lunch: a
     * day to credit ({@code ingestDay}) or, the same record, a credited day's corrected facts
     * ({@code PayrollCorrectionService}, step 2a-1).
     *
     * @param overtimeAllowed whether the vacancy allows overtime: the flag it was created with ({@link #assign})
     */
    public static PayrollIngestionRequest request(Assignment a, boolean overtimeAllowed,
                                                  PayrollIngestionRequest.Trial trial,
                                                  PayrollIngestionRequest.Day day) {
        return new PayrollIngestionRequest(a.applicationId(), a.vacancyId(), a.workerId(), a.companyId(),
                a.designationId(), a.companyAddressId(), a.payType(), a.payRate(), shift(), overtimeAllowed, trial,
                day);
    }

    /** A worked day from {@code checkIn} to {@code checkOut} (IST): not a week-off, no overtime, no units. */
    public static PayrollIngestionRequest.Day worked(LocalDate date, UUID attendanceId, LocalTime checkIn,
                                                     LocalTime checkOut) {
        return worked(date, attendanceId, checkIn, checkOut, false, null, null, false);
    }

    /**
     * A worked day from {@code checkIn} to {@code checkOut} (IST), its minutes inside the shift worked out as
     * attendance does with no grace ({@link #minutesInShift}).
     *
     * @param overtimeMinutes    the approved overtime minutes ({@code null} for none)
     * @param units              Piece Rate: the approved units ({@code null} for the other types)
     * @param weekOffWorkPayable on a worked week-off: whether its Week-off Work credit is payable now (always false on
     *                           any other day)
     */
    public static PayrollIngestionRequest.Day worked(LocalDate date, UUID attendanceId, LocalTime checkIn,
                                                     LocalTime checkOut, boolean weekOff, Integer overtimeMinutes,
                                                     BigDecimal units, boolean weekOffWorkPayable) {
        return new PayrollIngestionRequest.Day(date, PayrollIngestionRequest.DayKind.WORKED, weekOff, attendanceId,
                instant(date, checkIn), instant(date, checkOut), overtimeMinutes, units,
                minutesInShift(checkIn, checkOut), weekOffWorkPayable);
    }

    /** The minutes from check-in to check-out that fall inside the 09:00-18:00 shift (lunch included, no grace). */
    public static int minutesInShift(LocalTime checkIn, LocalTime checkOut) {
        LocalTime from = checkIn.isBefore(SHIFT_START) ? SHIFT_START : checkIn;
        LocalTime to = checkOut.isAfter(SHIFT_END) ? SHIFT_END : checkOut;
        return (int) Math.max(0, Duration.between(from, to).toMinutes());
    }

    /** The share of the shift those minutes pay (plan §18 AJ-8), by the method payroll itself uses. */
    static BigDecimal share(int minutesInShift) {
        return shift().share(minutesInShift);
    }

    /** The test vacancies' shift as payroll sees it: 09:00-18:00 with an unpaid lunch. */
    private static PayrollIngestionRequest.Shift shift() {
        return new PayrollIngestionRequest.Shift(SHIFT_START, SHIFT_END, LUNCH_MINUTES, false);
    }

    /**
     * Marks the company's month fully closed, as the two-step month close leaves it, so a credit made afterwards for one
     * of its days is paid in the next month that isn't fully closed (plan §18 AJ-17). Plain SQL, so any month can be
     * closed (the service only closes a month that has ended); the month must have no close row yet. It releases
     * nothing: a PENDING credit already in the month stays PENDING, which the real full close never leaves (it needs
     * the month released first). {@link #cleanUp} deletes it.
     *
     * @return the close row's id
     */
    UUID closeMonth(UUID companyId, YearMonth month) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO payroll_month_close (id, company_id, period_month, state, earnings_closed_at, "
                + "fully_closed_at, created_by, updated_by) VALUES (?, ?, ?, 'FULLY_CLOSED', now(), now(), 'test', "
                + "'test')", id, companyId, month.atDay(1));
        return id;
    }

    // ================================================================================================ clean-up

    /**
     * Deletes what the current test created, children first (design 20.6). First it waits until the day-credit
     * listener and the exit listener have attempted every publication about the test's assignments (plan §18 AP-4: a
     * day made final through the attendance services is credited in the background, after its transaction commits; an
     * ended assignment's Salary pay is released the same way, step 1i), so no listener works on rows being deleted, and
     * deletes those publications (a FAILED one would otherwise stay in the shared outbox). Then the credits' earning /
     * statutory / deduction lines, anomalies, credits (corrections first: each points at the credit it corrects, ON
     * DELETE RESTRICT), running totals and eligibility decisions of the test's workers; the correction headers of the
     * test's assignments (step 2a-1: their credits are gone now, and they point at attendance decisions, RESTRICT); the
     * month closes of the class's companies (a month left closed would send the next test's credits to a later month);
     * then the attendance rows (their attendance_approval decisions go with them: ON DELETE CASCADE) and leave rows,
     * deductions, the assignments' exit markers, applications (their settled marks go with them, plan §18 AP-5),
     * pay-terms periods and vacancies; finally the workers.
     * Payroll rows are deleted strictly (a failure fails the test: something was left behind). A worker that can't be
     * deleted is only logged - it is inert master data. When the wait times out nothing is deleted: the test fails
     * there, and the listener may still be working on its rows.
     */
    public void cleanUp() {
        try {
            List<UUID> assignmentIds = new ArrayList<>();
            for (UUID vacancyId : vacancyIds) {
                assignmentIds.addAll(jdbc.queryForList("SELECT id FROM vacancy_application WHERE vacancy_id = ?",
                        UUID.class, vacancyId));
            }
            CreditPublications.awaitAttempted(jdbc, assignmentIds);
            // An assignment ended through the real service also publishes the exit release (Salary pay released in
            // the background): wait for it too, so it never runs on into the deletes below.
            CreditPublications.awaitExitReleasesAttempted(jdbc, assignmentIds);
            for (UUID assignmentId : assignmentIds) {
                jdbc.update("DELETE FROM event_publication WHERE listener_id IN (?, ?) AND serialized_event LIKE ?",
                        CreditPublications.LISTENER_ID, CreditPublications.EXIT_RELEASE_LISTENER_ID,
                        "%" + assignmentId + "%");
            }
            for (UUID workerId : workerIds) {
                String credits = "(SELECT id FROM payroll_credit WHERE worker_id = ?)";
                jdbc.update("DELETE FROM payroll_credit_earning WHERE payroll_credit_id IN " + credits, workerId);
                jdbc.update("DELETE FROM payroll_credit_statutory WHERE payroll_credit_id IN " + credits, workerId);
                jdbc.update("DELETE FROM payroll_credit_deduction WHERE payroll_credit_id IN " + credits, workerId);
                jdbc.update("DELETE FROM payroll_anomaly WHERE worker_id = ?", workerId);
                // Frozen months (step 2c, V98; their rows go with them) point at the credits and the close rows.
                jdbc.update("DELETE FROM payroll_worker_month WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM payroll_credit WHERE worker_id = ? AND credit_type = 'CORRECTION'", workerId);
                jdbc.update("DELETE FROM payroll_credit WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM payroll_running_total WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM statutory_eligibility WHERE worker_id = ?", workerId);
            }
            for (UUID vacancyId : vacancyIds) {
                jdbc.update("DELETE FROM payroll_correction WHERE vacancy_application_id IN "
                        + "(SELECT id FROM vacancy_application WHERE vacancy_id = ?)", vacancyId);
            }
            for (UUID companyId : companyIds) {
                jdbc.update("DELETE FROM payroll_worker_month WHERE company_id = ?", companyId);
                jdbc.update("DELETE FROM payroll_month_close WHERE company_id = ?", companyId);
            }
            for (UUID vacancyId : vacancyIds) {
                String assignments = "(SELECT id FROM vacancy_application WHERE vacancy_id = ?)";
                jdbc.update("DELETE FROM attendance WHERE vacancy_application_id IN " + assignments, vacancyId);
                jdbc.update("DELETE FROM leave_application WHERE vacancy_application_id IN " + assignments, vacancyId);
            }
            for (UUID workerId : workerIds) {
                jdbc.update("DELETE FROM worker_deduction WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM worker_el_balance WHERE worker_id = ?", workerId);
            }
            for (UUID vacancyId : vacancyIds) {
                jdbc.update("DELETE FROM payroll_exit_release WHERE vacancy_application_id IN "
                        + "(SELECT id FROM vacancy_application WHERE vacancy_id = ?)", vacancyId);
                jdbc.update("DELETE FROM vacancy_application WHERE vacancy_id = ?", vacancyId);
                // Step 2e (V89): a pay terms change left by a test restricts deleting the vacancy (its worker rows,
                // its periods, a one-vacancy change row). Its rows go first; a TYPE change still naming another
                // vacancy is kept.
                List<UUID> changeIds = jdbc.queryForList("SELECT vacancy_pay_change_id FROM vacancy_pay_structure"
                        + " WHERE vacancy_id = ? AND vacancy_pay_change_id IS NOT NULL UNION SELECT id"
                        + " FROM vacancy_pay_change WHERE vacancy_id = ? UNION SELECT vacancy_pay_change_id FROM"
                        + " vacancy_pay_change_worker WHERE vacancy_id = ?", UUID.class, vacancyId, vacancyId,
                        vacancyId);
                jdbc.update("DELETE FROM vacancy_pay_change_worker WHERE vacancy_id = ?", vacancyId);
                jdbc.update("DELETE FROM vacancy_pay_component_value WHERE vacancy_pay_structure_id IN "
                        + "(SELECT id FROM vacancy_pay_structure WHERE vacancy_id = ?)", vacancyId);
                jdbc.update("DELETE FROM vacancy_pay_structure WHERE vacancy_id = ?", vacancyId);
                for (UUID changeId : changeIds) {
                    jdbc.update("DELETE FROM vacancy_pay_change c WHERE c.id = ? AND NOT EXISTS (SELECT 1 FROM"
                            + " vacancy_pay_structure p WHERE p.vacancy_pay_change_id = c.id) AND NOT EXISTS (SELECT 1"
                            + " FROM vacancy_pay_change_worker w WHERE w.vacancy_pay_change_id = c.id)", changeId);
                }
                jdbc.update("DELETE FROM vacancy WHERE id = ?", vacancyId);
            }
            for (UUID workerId : workerIds) {
                bestEffort("DELETE FROM worker WHERE id = ?", workerId);
            }
        } finally {
            workerIds.clear();
            vacancyIds.clear();
        }
    }

    /** Deletes the class's master data, newest first; anything still referenced elsewhere is only logged. */
    public void deleteMasterData() {
        if (skillCategoryId != null) {
            bestEffort("DELETE FROM minimum_wage_rate WHERE skill_category_id = ?", skillCategoryId);
        }
        for (UUID companyId : companyIds) {
            bestEffort("DELETE FROM attendance_setting WHERE company_id = ?", companyId);
            bestEffort("DELETE FROM payroll_change_notice_recipient WHERE company_id = ?", companyId);
            bestEffort("DELETE FROM company WHERE id = ?", companyId);
        }
        if (designationId != null) {
            bestEffort("DELETE FROM designation WHERE id = ?", designationId);
        }
        if (skillCategoryId != null) {
            bestEffort("DELETE FROM skill_category WHERE id = ?", skillCategoryId);
        }
        if (industryId != null) {
            bestEffort("DELETE FROM industry WHERE id = ?", industryId);
        }
        if (approverId != null) {
            bestEffort("DELETE FROM admin_user WHERE id = ?", approverId);
            approverId = null;
        }
        if (adminId != null) {
            bestEffort("DELETE FROM admin_user WHERE id = ?", adminId);
        }
        companyIds.clear();
    }

    private void bestEffort(String sql, UUID id) {
        try {
            jdbc.update(sql, id);
        } catch (RuntimeException e) {
            log.warn("Test clean-up left a row behind ({} with {}): {}", sql, id, e.getMessage());
        }
    }

    // ================================================================================================= helpers

    /** A stored 6-decimal amount (or a sum of them) rounded the way money is shown: 2 decimals, HALF_UP. */
    static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    /** Adds one column up over credits. */
    static BigDecimal sum(List<CreditRow> credits, Function<CreditRow, BigDecimal> column) {
        return credits.stream().map(column).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** {@code time} IST on {@code date}, as an instant. */
    static Instant instant(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(IST).toInstant();
    }

    /** {@code time} IST on {@code date}, as a JDBC-friendly timestamp with offset. */
    private static OffsetDateTime at(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(IST).toOffsetDateTime();
    }

    private static OffsetDateTime startOfDay(LocalDate date) {
        return date.atStartOfDay(IST).toOffsetDateTime();
    }

    private static PayoutFrequency payoutFrequencyOf(VacancyType type) {
        return switch (type) {
            case SALARY -> PayoutFrequency.MONTHLY;
            case DAILY, HOURLY, PIECE_RATE -> PayoutFrequency.DAILY;
        };
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
    }
}
