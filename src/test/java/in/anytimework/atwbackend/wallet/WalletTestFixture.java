package in.anytimework.atwbackend.wallet;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.wallet.application.WalletBalanceService;
import in.anytimework.atwbackend.wallet.application.WithdrawalService;
import in.anytimework.atwbackend.wallet.application.WithdrawalView;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import in.anytimework.atwbackend.worker.api.admin.dto.UpdateWorkerBankDetailRequest;
import in.anytimework.atwbackend.worker.application.WorkerBankDetailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;

/**
 * What the wallet tests need (wallet v1, build spec section 6), on top of {@link CreditTestFixture}.
 *
 * <ul>
 *   <li><b>Workers</b> with a bank account saved and verified the real way ({@link WorkerBankDetailService#update}
 *       then {@link WorkerBankDetailService#verify}; the stub bank confirms every account).</li>
 *   <li><b>Pay in every status</b>, made by the real payroll services: a Daily day is RELEASED at once, a Salary day
 *       is PENDING until its month is released, an unpaid trial day is HELD until the trial passes or fails. Days are
 *       in October 2026, which has ended. {@link #correctDay} makes payroll pay less for a day already paid.</li>
 *   <li><b>Withdrawals in any status</b> ({@link #withdrawal}), moved through the real {@link WithdrawalService}.</li>
 *   <li><b>Admins</b>: Super Admins, and staff holding exactly the permissions a test names. {@link #actingAs} signs
 *       one in for a call; {@link #authentication} is the same sign-in for MockMvc (it carries the {@code sv} claim the
 *       session filter checks).</li>
 *   <li><b>Time and settings.</b> {@link #useClock} runs the wallet's two services ({@link WithdrawalService},
 *       {@link WalletBalanceService}) on a test clock, and {@link #useRules} writes wallet settings in force on the
 *       test clock's day only ({@link #RULES_FROM}, far in the future). So a test controls the month and the rules,
 *       and no other test ever sees them.</li>
 * </ul>
 *
 * <p>Not a Spring bean: a test class builds one from its {@link ApplicationContext}, so it keeps the plain
 * {@code @SpringBootTest} configuration and the shared application context. Call {@link #createMasterData()} once
 * before the tests, {@link #cleanUp()} after each test and {@link #deleteMasterData()} after the last one. The tests
 * commit: {@link #cleanUp()} deletes the withdrawals of this fixture's workers first (a withdrawal blocks deleting its
 * worker), then this fixture's settings rows, then everything {@link CreditTestFixture#cleanUp()} deletes. Make
 * workers through this fixture (not {@link #credits()}) when they will have withdrawals.</p>
 */
public final class WalletTestFixture {

    private static final Logger log = LoggerFactory.getLogger(WalletTestFixture.class);

    /** India Standard Time: the zone of the application clock. */
    public static final ZoneId IST = CreditTestFixture.IST;

    /** The month the test pay is in (it has ended, so it can be released). */
    public static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    /** A Monday (4 Oct 2026 is a Sunday, the test vacancies' week-off). */
    public static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    public static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    public static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    public static final LocalDate OCT_8 = LocalDate.of(2026, 10, 8);
    /** A Friday. */
    public static final LocalDate OCT_9 = LocalDate.of(2026, 10, 9);
    /** A Monday. */
    public static final LocalDate OCT_12 = LocalDate.of(2026, 10, 12);

    /** A Daily rate well above the test minimum wage: one full day pays a few hundred rupees net. */
    public static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    /** A monthly salary well above the test minimum wage. */
    public static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    /** The length of the test trials, in paid hours (a Daily trial is set in hours). */
    public static final int TRIAL_HOURS = 4;

    /** The bank account {@link #workerWithVerifiedBank()} saves. */
    public static final String ACCOUNT_HOLDER = "Ramesh Kumar";
    public static final String BANK_NAME = "State Bank of India";
    public static final String ACCOUNT_NUMBER = "31234567890";
    public static final String ACCOUNT_LAST4 = "7890";
    public static final String IFSC = "SBIN0001234";

    /**
     * The day the settings written by {@link #useRules} start. Far in the future, so they are never in force on a
     * real day and no other test sees them.
     */
    public static final LocalDate RULES_FROM = LocalDate.of(2300, 3, 1);
    /** Where {@link #useTestClock()} starts: 11:00 India time on 16 March 2300, in the month of {@link #RULES_FROM}. */
    public static final LocalDateTime TEST_NOW = LocalDateTime.of(2300, 3, 16, 11, 0);
    /** A time before the wallet settings start (V99 seeds them from 01-Jan-2026): no setting is in force then. */
    public static final LocalDateTime BEFORE_SETTINGS = LocalDateTime.of(2025, 6, 16, 11, 0);

    /** The reasons {@link #withdrawal} closes a withdrawal with. */
    public static final String FAILED_REASON = "The bank says the account is closed";
    public static final String RETURNED_REASON = "The bank sent the money back";
    public static final String REJECT_REASON = "Finance could not confirm the request";

    /** An unpaid trial whose outcome isn't known yet: the day's credits are saved HELD. */
    private static final PayrollIngestionRequest.Trial UNPAID_TRIAL_UNDECIDED =
            new PayrollIngestionRequest.Trial(true, false, false);
    /** The reason on every settings row this fixture writes: how {@link #cleanUp()} finds them. */
    private static final String RULES_REASON = "Wallet test rules, deleted after the test";
    private static final String CORRECTION_REASON = "Wallet test: the day was shorter";
    private static final String CLOCK_FIELD = "clock";
    private static final String PASSWORD = "Whatever@123";

    private final CreditTestFixture credits;
    private final JdbcTemplate jdbc;
    private final PayrollCreditIngestionService ingestion;
    private final PayrollMonthCloseService monthCloses;
    private final PayrollCorrectionService corrections;
    private final WorkerBankDetailService bankDetails;
    private final AdminUserRepository adminUsers;
    private final AdminRoleService roleService;
    private final AdminStaffService staffService;
    private final PasswordEncoder passwordEncoder;
    private final JwtAuthenticationConverter jwtAuthenticationConverter;
    private final Clock clock;
    private final WithdrawalService withdrawals;
    private final Object withdrawalServiceTarget;
    private final Object balanceServiceTarget;

    /** The workers the current test made; {@link #cleanUp()} deletes their withdrawals and forgets them. */
    private final Set<UUID> workerIds = new LinkedHashSet<>();
    /** The admins and roles of the class; {@link #deleteMasterData()} deletes them. */
    private final List<UUID> adminIds = new ArrayList<>();
    private final List<UUID> roleIds = new ArrayList<>();
    /** The Super Admin who creates the staff roles and accounts, made on first use. */
    private UUID setupAdminId;
    /** The services' real clocks while a test clock is in use; {@code null} otherwise. */
    private Clock realWithdrawalClock;
    private Clock realBalanceClock;

    public WalletTestFixture(ApplicationContext context) {
        this.credits = new CreditTestFixture(context);
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.ingestion = context.getBean(PayrollCreditIngestionService.class);
        this.monthCloses = context.getBean(PayrollMonthCloseService.class);
        this.corrections = context.getBean(PayrollCorrectionService.class);
        this.bankDetails = context.getBean(WorkerBankDetailService.class);
        this.adminUsers = context.getBean(AdminUserRepository.class);
        this.roleService = context.getBean(AdminRoleService.class);
        this.staffService = context.getBean(AdminStaffService.class);
        this.passwordEncoder = context.getBean(PasswordEncoder.class);
        this.jwtAuthenticationConverter = context.getBean(JwtAuthenticationConverter.class);
        this.clock = context.getBean(Clock.class);
        this.withdrawals = context.getBean(WithdrawalService.class);
        this.withdrawalServiceTarget = AopTestUtils.getUltimateTargetObject(withdrawals);
        this.balanceServiceTarget = AopTestUtils.getUltimateTargetObject(context.getBean(WalletBalanceService.class));
    }

    /** A worker who can be paid and has Released pay: see {@link #payableWorker}. */
    public record PayableWorker(UUID workerId, Assignment daily, List<CreditRow> credits) {
    }

    // ============================================================================================ set-up / clean-up

    /** Creates the data the class's tests share ({@link CreditTestFixture#createMasterData()}). */
    public void createMasterData() {
        deleteRules();
        credits.createMasterData();
    }

    /** The payroll fixture this one builds on, for what this one doesn't offer. */
    public CreditTestFixture credits() {
        return credits;
    }

    /**
     * Deletes what the current test made, in an order the foreign keys allow: puts the services' real clock back,
     * deletes the withdrawals of this fixture's workers (and any requested by this fixture's admins), deletes the
     * settings rows {@link #useRules} wrote, undoes a soft delete, then runs {@link CreditTestFixture#cleanUp()}.
     */
    public void cleanUp() {
        try {
            restoreClock();
        } finally {
            try {
                for (UUID workerId : workerIds) {
                    jdbc.update("DELETE FROM wallet_withdrawal WHERE worker_id = ?", workerId);
                    jdbc.update("UPDATE worker SET deleted_at = NULL WHERE id = ?", workerId);
                }
                for (UUID adminId : adminIds) {
                    jdbc.update("DELETE FROM wallet_withdrawal WHERE requested_by_admin_id = ?", adminId);
                }
                deleteRules();
            } finally {
                workerIds.clear();
                credits.cleanUp();
            }
        }
    }

    /**
     * Deletes the class's master data ({@link CreditTestFixture#deleteMasterData()}), then this fixture's admins and
     * roles. Deleting an admin also deletes their role links and invite tokens; audit rows keep the action without
     * the actor. Anything still referenced is only logged.
     */
    public void deleteMasterData() {
        try {
            restoreClock();
            deleteRules();
            credits.deleteMasterData();
        } finally {
            for (UUID adminId : adminIds) {
                bestEffort("DELETE FROM wallet_withdrawal WHERE requested_by_admin_id = ?", adminId);
                bestEffort("DELETE FROM admin_user WHERE id = ?", adminId);
            }
            for (UUID roleId : roleIds) {
                bestEffort("DELETE FROM admin_role WHERE id = ?", roleId);
            }
            adminIds.clear();
            roleIds.clear();
            setupAdminId = null;
        }
    }

    // ===================================================================================================== clock

    /**
     * Runs {@link WithdrawalService} and {@link WalletBalanceService} on a test clock that starts at
     * {@code indiaTime} (India time) and moves on one second each time it is read, so every withdrawal gets its own
     * time and a test never crosses a day. {@link #restoreClock()} (or {@link #cleanUp()}) puts the real clock back.
     * Only the wallet services: payroll keeps the real clock.
     */
    public void useClock(LocalDateTime indiaTime) {
        Clock testClock = new SteppingClock(indiaTime.atZone(IST).toInstant(), IST, new AtomicLong());
        if (realWithdrawalClock == null) {
            realWithdrawalClock = (Clock) ReflectionTestUtils.getField(withdrawalServiceTarget, CLOCK_FIELD);
            realBalanceClock = (Clock) ReflectionTestUtils.getField(balanceServiceTarget, CLOCK_FIELD);
        }
        ReflectionTestUtils.setField(withdrawalServiceTarget, CLOCK_FIELD, testClock);
        ReflectionTestUtils.setField(balanceServiceTarget, CLOCK_FIELD, testClock);
    }

    /** {@link #useClock} at {@link #TEST_NOW}: the day the rules of {@link #useRules} are in force. */
    public void useTestClock() {
        useClock(TEST_NOW);
    }

    /** Puts the services' real clock back. Does nothing when no test clock is in use. */
    public void restoreClock() {
        if (realWithdrawalClock != null) {
            ReflectionTestUtils.setField(withdrawalServiceTarget, CLOCK_FIELD, realWithdrawalClock);
            ReflectionTestUtils.setField(balanceServiceTarget, CLOCK_FIELD, realBalanceClock);
            realWithdrawalClock = null;
            realBalanceClock = null;
        }
    }

    // ================================================================================================== settings

    /**
     * The wallet settings from {@link #RULES_FROM}: one committed row per key, with this fixture's reason. On the
     * test clock's day ({@link #useTestClock()}) they are the rules in force; on a real day the seeded values still
     * are. Replaces the rows an earlier call wrote. Without a call, the seeded values (minimum ₹1.00, 4 free
     * withdrawals a month, no charge) are in force on the test day too.
     *
     * @param minimumAmount the minimum withdrawal, e.g. "100.00"
     * @param freePerMonth  the free withdrawals per month
     * @param extraCharge   the charge per extra withdrawal, e.g. "10.00"
     */
    public void useRules(String minimumAmount, int freePerMonth, String extraCharge) {
        deleteRules();
        insertSetting("MIN_WITHDRAWAL_AMOUNT", new BigDecimal(minimumAmount));
        insertSetting("FREE_WITHDRAWALS_PER_MONTH", BigDecimal.valueOf(freePerMonth));
        insertSetting("EXTRA_WITHDRAWAL_CHARGE", new BigDecimal(extraCharge));
    }

    private void insertSetting(String key, BigDecimal value) {
        jdbc.update("INSERT INTO wallet_setting (id, setting_key, setting_value, effective_from, status, reason, "
                        + "created_by) VALUES (?, ?, ?, ?, 'ACTIVE', ?, 'test')",
                UUID.randomUUID(), key, value, RULES_FROM, RULES_REASON);
    }

    private void deleteRules() {
        jdbc.update("DELETE FROM wallet_setting WHERE reason = ?", RULES_REASON);
    }

    // =================================================================================================== workers

    /** A new ACTIVE worker with no bank account. */
    public UUID worker() {
        UUID workerId = credits.newWorker();
        workerIds.add(workerId);
        return workerId;
    }

    /** A new ACTIVE worker whose bank account ({@link #ACCOUNT_NUMBER} and the rest) is saved and verified. */
    public UUID workerWithVerifiedBank() {
        UUID workerId = worker();
        saveBank(workerId, ACCOUNT_HOLDER, BANK_NAME, ACCOUNT_NUMBER, IFSC);
        verifyBank(workerId);
        return workerId;
    }

    /**
     * Saves the worker's bank account through the worker module, as the admin screen does. Any field may be
     * {@code null}. Saving clears an earlier verification.
     */
    public void saveBank(UUID workerId, String accountHolderName, String bankName, String accountNumber,
                         String ifscCode) {
        bankDetails.update(workerId, new UpdateWorkerBankDetailRequest(accountHolderName, bankName, accountNumber,
                ifscCode));
    }

    /** Verifies the saved bank account through the worker module (the stub bank confirms any account). */
    public void verifyBank(UUID workerId) {
        bankDetails.verify(workerId);
    }

    /**
     * A worker the wallet can pay: a verified bank account and a Daily assignment for October 2026 with a full
     * 09:00-18:00 day credited on each of {@code daysWorked} (RELEASED at once). With no day, the worker has nothing
     * to withdraw.
     */
    public PayableWorker payableWorker(LocalDate... daysWorked) {
        UUID workerId = workerWithVerifiedBank();
        Assignment daily = daily(workerId);
        List<CreditRow> paid = new ArrayList<>();
        for (LocalDate date : daysWorked) {
            paid.add(workedDay(daily, date));
        }
        return new PayableWorker(workerId, daily, List.copyOf(paid));
    }

    /** Soft-deletes the worker with SQL (sets {@code deleted_at}); {@link #undelete} or {@link #cleanUp()} undo it. */
    public void softDelete(UUID workerId) {
        jdbc.update("UPDATE worker SET deleted_at = now() WHERE id = ?", workerId);
    }

    /** Undoes {@link #softDelete}. */
    public void undelete(UUID workerId) {
        jdbc.update("UPDATE worker SET deleted_at = NULL WHERE id = ?", workerId);
    }

    // ======================================================================================================= pay

    /** A Daily assignment at the master company for October 2026, no trial: each worked day is RELEASED at once. */
    public Assignment daily(UUID workerId) {
        return credits.assign(workerId, credits.company(), VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null,
                null, false);
    }

    /**
     * A Salary assignment for October 2026 at a company of its own (so releasing its month touches no other test
     * pay): each worked day is PENDING until {@link #releaseMonth}.
     */
    public Assignment salary(UUID workerId) {
        return credits.assign(workerId, credits.newCompany(), VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31, false,
                null, null, false);
    }

    /**
     * A Daily assignment at the master company for October 2026 with an unpaid trial of {@link #TRIAL_HOURS} hours:
     * see {@link #heldTrialDay}.
     */
    public Assignment unpaidTrial(UUID workerId) {
        return credits.assign(workerId, credits.company(), VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null,
                TRIAL_HOURS, false);
    }

    /**
     * A full 09:00-18:00 day on {@code date}, handed to payroll the way attendance hands over a day that became final
     * ({@link PayrollCreditIngestionService#ingestDay}). Returns the day's credit: RELEASED for a Daily assignment,
     * PENDING for a Salary one.
     */
    public CreditRow workedDay(Assignment a, LocalDate date) {
        UUID attendanceId = credits.present(a, date, SHIFT_START, SHIFT_END, null);
        int made = ingestion.ingestDay(credits.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END));
        if (made != 1) {
            throw new IllegalStateException("Payroll made " + made + " credits for " + date + ", not 1");
        }
        return creditOn(a, date);
    }

    /** The same day inside an unpaid trial that hasn't passed yet ({@link #unpaidTrial}): its credit is saved HELD. */
    public CreditRow heldTrialDay(Assignment a, LocalDate date) {
        UUID attendanceId = credits.present(a, date, SHIFT_START, SHIFT_END, null);
        PayrollIngestionRequest.Day day = CreditTestFixture.worked(date, attendanceId, SHIFT_START, SHIFT_END);
        int made = ingestion.ingestDay(CreditTestFixture.request(a, false, UNPAID_TRIAL_UNDECIDED, day));
        CreditRow credit = creditOn(a, date);
        if (made != 1 || !"HELD".equals(credit.status())) {
            throw new IllegalStateException("Expected one HELD credit for " + date + ", got " + made + " and "
                    + credit.status());
        }
        return credit;
    }

    /** The trial passed: payroll releases its HELD credits. */
    public void passTrial(Assignment a) {
        ingestion.releaseHeldCredits(a.applicationId());
    }

    /** The trial failed: payroll forfeits its HELD credits, which then never count anywhere. */
    public void failTrial(Assignment a) {
        ingestion.forfeitHeldCredits(a.applicationId());
    }

    /**
     * Releases the month for the assignment's company ({@link PayrollMonthCloseService#closeEarnings}, as the System):
     * its PENDING Salary pay becomes RELEASED. Returns how many credits were released.
     */
    public int releaseMonth(Assignment a, YearMonth month) {
        return monthCloses.closeEarnings(a.companyId(), month, null).creditsReleased();
    }

    /**
     * Payroll pays less for a day it already paid: the day is corrected to end at {@code checkOut}, through the real
     * {@link PayrollCorrectionService}, under a new approved decision of the day's attendance row. Asked for by
     * {@code makerAdminId} and approved by {@code checkerAdminId} (two different admins). A Daily day's correction is
     * RELEASED at once, so it lowers the worker's Released pay. Once per day: a second correction of the same day
     * would need the first decision superseded. Returns the correction's net change (below 0 for a shorter day).
     */
    public BigDecimal correctDay(Assignment a, CreditRow day, LocalTime checkOut, UUID makerAdminId,
                                 UUID checkerAdminId) {
        PayrollIngestionRequest corrected = CreditTestFixture.request(a, false, PayrollIngestionRequest.Trial.NONE,
                CreditTestFixture.worked(day.date(), day.attendanceId(), SHIFT_START, checkOut));
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        UUID approvalId = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                        + "decided_by_admin_id, decided_at) VALUES (?, ?, 'NORMAL_DAY', 'APPROVED', now(), ?, now())",
                approvalId, day.attendanceId(), checkerAdminId);
        corrections.correctDay(corrected, new CorrectionMeta(approvalId, CORRECTION_REASON, makerAdminId,
                checkerAdminId, false, preview.fingerprint()));
        return preview.netChange();
    }

    /** The assignment's one original credit on {@code date} (corrections left out), read back from the database. */
    public CreditRow creditOn(Assignment a, LocalDate date) {
        List<CreditRow> found = credits.credits(a.applicationId()).stream()
                .filter(c -> c.date().equals(date) && !"CORRECTION".equals(c.type()))
                .toList();
        if (found.size() != 1) {
            throw new IllegalStateException("Expected one credit on " + date + ", found " + found.size());
        }
        return found.get(0);
    }

    // =============================================================================================== withdrawals

    /**
     * A withdrawal of {@code amount} for the worker, asked for by {@code requesterId} and moved to {@code status} the
     * allowed way through the real {@link WithdrawalService}: by {@code payerId} (another admin), except a cancel,
     * which the requester does with no reason. Failed, returned and rejected ones get a plain reason; a paid one a
     * fresh UTR. Returns the withdrawal as it then is.
     */
    public WithdrawalView withdrawal(UUID workerId, BigDecimal amount, WithdrawalStatus status, UUID requesterId,
                                     UUID payerId) {
        WithdrawalView requested = withdrawals.request(workerId, amount, requesterId);
        return switch (status) {
            case REQUESTED -> requested;
            case PROCESSING -> processing(requested, payerId);
            case PAID -> paid(processing(requested, payerId), payerId);
            case FAILED -> {
                WithdrawalView processing = processing(requested, payerId);
                yield withdrawals.markFailed(processing.id(), processing.version(), FAILED_REASON, payerId);
            }
            case RETURNED -> {
                WithdrawalView paid = paid(processing(requested, payerId), payerId);
                yield withdrawals.markReturned(paid.id(), paid.version(), RETURNED_REASON, payerId);
            }
            case REJECTED -> withdrawals.reject(requested.id(), requested.version(), REJECT_REASON, payerId);
            case CANCELLED -> withdrawals.cancel(requested.id(), requested.version(), null, requesterId);
        };
    }

    private WithdrawalView processing(WithdrawalView requested, UUID payerId) {
        return withdrawals.startProcessing(requested.id(), requested.version(), payerId);
    }

    private WithdrawalView paid(WithdrawalView processing, UUID payerId) {
        return withdrawals.markPaid(processing.id(), processing.version(), uniqueUtr(), payerId);
    }

    // ==================================================================================================== admins

    /** A new active Super Admin (passes every permission check, but not the two-person rule). */
    public UUID superAdmin() {
        String username = "wallet-it-super-" + unique();
        UUID id = adminUsers.save(new AdminUser(username, username + "@example.com", passwordEncoder.encode(PASSWORD),
                "Wallet IT Super Admin", null, true, false)).getId();
        adminIds.add(id);
        return id;
    }

    /**
     * A new staff admin holding exactly {@code permissionCodes}, through a role of their own, created the real way
     * (role, then staff account) by a setup Super Admin. Copied from {@code DeductionAuthorizationIntegrationTest}.
     */
    public UUID staff(String... permissionCodes) {
        UUID setupActor = setupAdmin();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Wallet IT Role " + unique(), null, List.of(permissionCodes)),
                "127.0.0.1", "JUnit"));
        roleIds.add(role.id());
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "wallet-it-staff-" + unique() + "@example.com", "Wallet IT Staff",
                        null, List.of(role.id())), "127.0.0.1", "JUnit"));
        adminIds.add(staff.id());
        return staff.id();
    }

    private UUID setupAdmin() {
        if (setupAdminId == null) {
            setupAdminId = superAdmin();
        }
        return setupAdminId;
    }

    /**
     * The admin signed in, as the login would issue the token and the application's own converter reads it: the
     * subject, the security version ({@code sv}), and {@code SUPER_ADMIN} or the admin's permission codes. Works for
     * {@link #actingAs} and for MockMvc ({@code SecurityMockMvcRequestPostProcessors.authentication(...)}).
     */
    public Authentication authentication(UUID adminId) {
        AdminUser admin = adminUsers.findById(adminId)
                .orElseThrow(() -> new IllegalStateException("No admin " + adminId));
        List<String> authorities = admin.isSuperAdmin()
                ? List.of("SUPER_ADMIN")
                : adminUsers.findPermissionCodes(adminId);
        Instant now = clock.instant();
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(adminId.toString())
                .claim("sv", admin.getSecurityVersion())
                .claim("super_admin", admin.isSuperAdmin())
                .claim("authorities", authorities)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        return jwtAuthenticationConverter.convert(jwt);
    }

    /** Runs {@code action} with {@code adminId} signed in, then signs out. */
    public <T> T actingAs(UUID adminId, Supplier<T> action) {
        SecurityContextHolder.getContext().setAuthentication(authentication(adminId));
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** The same for an action that returns nothing. */
    public void actingAs(UUID adminId, Runnable action) {
        actingAs(adminId, () -> {
            action.run();
            return null;
        });
    }

    // =================================================================================================== reading

    /** The withdrawal's {@code bank_account_number} exactly as stored: ciphertext, never the account number. */
    public String storedAccountNumber(UUID withdrawalId) {
        return jdbc.queryForObject("SELECT bank_account_number FROM wallet_withdrawal WHERE id = ?", String.class,
                withdrawalId);
    }

    /** How many withdrawal rows the worker has, in any status. */
    public int withdrawalCount(UUID workerId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM wallet_withdrawal WHERE worker_id = ?",
                Integer.class, workerId);
        return count == null ? 0 : count;
    }

    /** A bank reference (UTR) no other test uses: "WIT" and 13 digits. */
    public static String uniqueUtr() {
        return String.format("WIT%013d", ThreadLocalRandom.current().nextLong(10_000_000_000_000L));
    }

    // =================================================================================================== helpers

    private void bestEffort(String sql, UUID id) {
        try {
            jdbc.update(sql, id);
        } catch (RuntimeException e) {
            log.warn("Wallet test clean-up left a row behind ({} with {}): {}", sql, id, e.getMessage());
        }
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * A clock that starts at a given instant and moves on one second each time it is read. Thread-safe. Clocks made
     * by {@link #withZone} share the count.
     */
    private static final class SteppingClock extends Clock {

        private final Instant start;
        private final ZoneId zone;
        private final AtomicLong reads;

        private SteppingClock(Instant start, ZoneId zone, AtomicLong reads) {
            this.start = start;
            this.zone = zone;
            this.reads = reads;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId newZone) {
            return new SteppingClock(start, newZone, reads);
        }

        @Override
        public Instant instant() {
            return start.plusSeconds(reads.getAndIncrement());
        }
    }
}
