package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanyNoticeContact;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.notification.domain.NotificationLogRepository;
import in.anytimework.atwbackend.notification.domain.NotificationStatus;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeRecipientWriter.Outcome;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeRecipientWriter.Recipient;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeStatus;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNotice;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRecipient;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRecipientRepository;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRepository;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingService;
import in.anytimework.atwbackend.payroll.settings.application.ScheduleSettingChangeCommand;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryChangeResult;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryProposal;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The payroll change notices on the real database (payroll redesign step 2d, spec C6): who is emailed when a change is
 * saved, reminded a few days before it starts, and told when it is withdrawn, what each notice records, and that a
 * re-run (or two runs at once) never emails a company twice.
 *
 * <ul>
 *   <li>A change: one CHANGE notice, one recipient row and one queued email per affected company with an active owner;
 *       a company without one is counted in the summary; a re-run queues nothing new; two runs at once tell each
 *       company once.</li>
 *   <li>A change cancelled before its notice went out: DONE with nobody told, and its withdrawal tells nobody.</li>
 *   <li>A withdrawal: the companies told about the change, at the email they were told at, and no other.</li>
 *   <li>A late government notice: told with its own wording, never reminded.</li>
 *   <li>Reminders: only inside the window (counted in India), once, to the companies affected when the reminder goes
 *       out; never for a change saved inside the window, nor after a withdrawal.</li>
 *   <li>A reminder a failed run left PENDING: finished by the next run while its change is ahead; closed by the
 *       change's withdrawal, or by the first run on or after the change's date (counted in the run's line).</li>
 *   <li>A company reached after its notice is DONE (another run finished it): told nothing, for each notice kind.</li>
 *   <li>A statutory change saved and then cancelled through the real {@link StatutoryService}: the listener sends the
 *       CHANGE notice after the save commits (with the saved reason), and the WITHDRAWN one after the cancel.</li>
 *   <li>A Payroll Setting that reaches running vacancies, through the real {@link PayrollSettingService}: the listener
 *       tells the companies, and the email leaves the reason out (it is internal).</li>
 *   <li>A Payroll Setting that reaches no running vacancy (scope NONE): the save publishes nothing and no notice is
 *       ever written; a change that no longer exists is skipped the same way.</li>
 * </ul>
 *
 * <p><b>How.</b> {@link CreditTestFixture} creates, once for the class, three companies with active owners and four
 * Daily vacancies (two at the first company) in its own skill category, running from today to far in the future;
 * each test works on a change from its own far-future date, so no other data is affected and no other notice falls in
 * its reminder window. The minimum wage changes are rows saved straight through the repository (which publishes no
 * event), and the service is called the way the listener calls it; the statutory and setting tests go through the real
 * services and their events. "Queued" emails are the {@code EmailRequestedEvent} publications in the outbox
 * ({@code event_publication}, kept after delivery, with the email's variables), and the delivered ones the
 * {@code notification_log} rows the dev log sender leaves. The tests commit; each deletes its notices, publications,
 * logs and changes afterwards and puts the owners and vacancies back as they were, and the class deletes the
 * fixture's data at the end.</p>
 *
 * <p>The change-notice switch ({@code atw.payroll.change-notices.enabled}) is on for this class: the test profile has
 * it off, so the listener runs only here (in a Spring context of its own).</p>
 */
@SpringBootTest(properties = "atw.payroll.change-notices.enabled=true")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChangeNoticeServiceIntegrationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final String ON_THEIR_WAY = "status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')";
    private static final String EMAIL_EVENT = "in.anytimework.atwbackend.notification.application.EmailRequestedEvent";
    /** Above the fixture's minimum wage of 300 a day (Basic at the floor plus Included Benefits needs 340). */
    private static final BigDecimal PAY_RATE = new BigDecimal("500.00");
    private static final BigDecimal NEW_MINIMUM_WAGE = new BigDecimal("350.00");
    private static final String STATUTORY_CATEGORY = "ESIC";
    private static final String STATUTORY_ROW = "Employee ESIC";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;
    @Autowired
    private JsonMapper json;
    @Autowired
    private ChangeNoticeService service;
    @Autowired
    private ChangeNoticeRecipientWriter writer;
    @Autowired
    private ChangeFactsReader factsReader;
    @Autowired
    private PayrollChangeNoticeRepository notices;
    @Autowired
    private PayrollChangeNoticeRecipientRepository recipients;
    @Autowired
    private MinimumWageRateRepository minimumWageRates;
    @Autowired
    private MinimumWageRateLookupService minimumWages;
    @Autowired
    private StatutoryService statutory;
    @Autowired
    private PayrollSettingService settings;
    @Autowired
    private PayrollSettingReader settingReader;
    @Autowired
    private CompanyLookupService companies;
    @Autowired
    private NotificationLogRepository notificationLogs;

    private CreditTestFixture fx;
    private LocalDate today;
    /** Where every vacancy of the class ends: after every test's change. */
    private LocalDate farEnd;
    private Company first;
    private Company second;
    private Company third;
    private final List<Assignment> vacancies = new ArrayList<>();
    /** The vacancy of {@link #second} (a test moves its end date, the clean-up moves it back). */
    private Assignment secondsVacancy;
    private UUID stateId;
    private UUID skillCategoryId;
    /** Each company's owner as the class started: name and email. */
    private final Map<UUID, CompanyNoticeContact> owners = new LinkedHashMap<>();

    /** What the current test made; deleted after it. */
    private final Set<UUID> sources = new LinkedHashSet<>();
    private final Set<UUID> rateIds = new LinkedHashSet<>();
    private final Set<UUID> statutoryVersionIds = new LinkedHashSet<>();
    private final Set<UUID> settingIds = new LinkedHashSet<>();
    /** Emails a test gave an owner besides the class's own (their queued emails are deleted too). */
    private final Set<String> otherEmails = new LinkedHashSet<>();

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        today = LocalDate.now(clock);
        farEnd = today.plusDays(10_000);
        first = fx.company();
        second = fx.newCompany();
        third = fx.newCompany();
        vacancies.add(dailyVacancy(first));
        vacancies.add(dailyVacancy(first));
        secondsVacancy = dailyVacancy(second);
        vacancies.add(secondsVacancy);
        vacancies.add(dailyVacancy(third));
        stateId = jdbc.queryForObject("SELECT state_id FROM company_address WHERE id = ?", UUID.class,
                first.addressId());
        skillCategoryId = jdbc.queryForObject("SELECT skill_category_id FROM designation WHERE id = ?", UUID.class,
                vacancies.get(0).designationId());
        owners.putAll(companies.noticeContacts(List.of(first.id(), second.id(), third.id())));
        assertThat(owners).as("each company has an active owner to email").hasSize(3);
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            for (UUID source : sources) {
                await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> count("SELECT count(*) "
                        + "FROM event_publication WHERE listener_id LIKE 'payroll.change-notice.%' "
                        + "AND serialized_event LIKE ? AND " + ON_THEIR_WAY, "%" + source + "%") == 0);
            }
            for (String email : allEmails()) {
                await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> count("SELECT count(*) "
                        + "FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? AND "
                        + ON_THEIR_WAY, EMAIL_EVENT, "%\"" + email + "\"%") == 0);
            }
        } finally {
            for (UUID source : sources) {
                jdbc.update("DELETE FROM payroll_change_notice_recipient WHERE notice_id IN "
                        + "(SELECT id FROM payroll_change_notice WHERE source_id = ?)", source);
                jdbc.update("DELETE FROM payroll_change_notice WHERE source_id = ?", source);
                jdbc.update("DELETE FROM event_publication WHERE listener_id LIKE 'payroll.change-notice.%' "
                        + "AND serialized_event LIKE ?", "%" + source + "%");
            }
            for (String email : allEmails()) {
                jdbc.update("DELETE FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? "
                        + "AND serialized_event LIKE ?", EMAIL_EVENT, "%" + ChangeNoticeEmail.TEMPLATE_CODE + "%",
                        "%\"" + email + "\"%");
                jdbc.update("DELETE FROM notification_log WHERE recipient = ? AND template_code = ?", email,
                        ChangeNoticeEmail.TEMPLATE_CODE);
            }
            for (UUID versionId : statutoryVersionIds) {
                jdbc.update("DELETE FROM statutory_component_rate WHERE statutory_category_version_id = ?", versionId);
                jdbc.update("DELETE FROM statutory_category_version WHERE id = ?", versionId);
            }
            settingIds.forEach(id -> jdbc.update("DELETE FROM payroll_setting WHERE id = ?", id));
            rateIds.forEach(id -> jdbc.update("DELETE FROM minimum_wage_rate WHERE id = ?", id));
            owners.forEach((companyId, owner) -> jdbc.update("UPDATE company_user SET status = 'ACTIVE', email = ? "
                    + "WHERE company_id = ? AND role = 'OWNER'", owner.ownerEmail(), companyId));
            vacancies.forEach(a -> jdbc.update("UPDATE vacancy SET end_date = ? WHERE id = ?", farEnd, a.vacancyId()));
            sources.clear();
            rateIds.clear();
            statutoryVersionIds.clear();
            settingIds.clear();
            otherEmails.clear();
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            try {
                fx.cleanUp();
            } finally {
                fx.deleteMasterData();
            }
        }
    }

    // ============================================================================================== the change

    @Test
    void aChange_tellsEachAffectedCompanyWithAnActiveOwnerOnce_andCountsTheOthers() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date,
                "Notification 12/2027"));
        disableOwner(third);

        String summary = service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);

        assertThat(summary).isEqualTo("Queued 2 emails; 1 affected company has no active owner to email.");
        PayrollChangeNotice notice = notice(rateId, ChangeNoticeKind.CHANGE).orElseThrow();
        assertThat(notice.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(notice.getCompletedAt()).isNotNull();
        assertThat(notice.getCompaniesNotified()).isEqualTo(2);
        assertThat(notice.getLastSummary()).isEqualTo(summary);
        assertThat(notice.getTitle()).isEqualTo(minimumWageTitle(rateId));
        assertThat(notice.getEffectiveFrom()).isEqualTo(date);
        assertThat(notice.isLateNotice()).isFalse();
        Map<UUID, PayrollChangeNoticeRecipient> told = told(notice);
        assertThat(told).containsOnlyKeys(first.id(), second.id());
        assertTold(told, first, email(first), 2);
        assertTold(told, second, email(second), 1);
        assertEmails(1, 1, 0);
        assertThat(emailsTo(email(first), "Notification 12/2027")).as("a minimum wage change's reason is sent").isOne();

        String rerun = service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);

        assertThat(rerun).as("a done notice is never sent again").isEqualTo(summary);
        assertThat(told(notice)).hasSize(2);
        assertEmails(1, 1, 0);
        awaitSent(email(first), "Anytime Work: " + minimumWageTitle(rateId) + " from " + ChangeNoticeEmail.date(date));
    }

    /** Two runs at once (the outbox retrying while the first still runs): each company is told exactly once. */
    @Test
    void twoRunsAtOnce_tellEachCompanyOnce() throws Exception {
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, farDate(), null));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            Callable<String> run = () -> {
                go.await();
                return service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
            };
            Future<String> one = pool.submit(run);
            Future<String> other = pool.submit(run);
            go.countDown();
            assertThat(one.get(60, TimeUnit.SECONDS)).isNotBlank();
            assertThat(other.get(60, TimeUnit.SECONDS)).isNotBlank();
        } finally {
            pool.shutdownNow();
        }

        PayrollChangeNotice notice = notice(rateId, ChangeNoticeKind.CHANGE).orElseThrow();
        assertThat(notice.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(notice.getCompaniesNotified()).isEqualTo(3);
        assertThat(told(notice)).containsOnlyKeys(first.id(), second.id(), third.id());
        assertEmails(1, 1, 1);
    }

    @Test
    void aChangeCancelledBeforeItsNoticeWentOut_isDoneWithNobodyTold() {
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, farDate(), null));
        deactivateRate(rateId);

        assertThat(service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId))
                .isEqualTo(ChangeNoticeService.CANCELLED_BEFORE_SENT);

        PayrollChangeNotice notice = notice(rateId, ChangeNoticeKind.CHANGE).orElseThrow();
        assertThat(notice.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(notice.getCompletedAt()).isNotNull();
        assertThat(notice.getCompaniesNotified()).isZero();
        assertThat(told(notice)).isEmpty();
        assertEmails(0, 0, 0);

        assertThat(service.notifyWithdrawn(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId))
                .isEqualTo(ChangeNoticeService.NOBODY_TOLD);
        PayrollChangeNotice withdrawal = notice(rateId, ChangeNoticeKind.WITHDRAWN).orElseThrow();
        assertThat(withdrawal.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(withdrawal.getCompaniesNotified()).isZero();
        assertEmails(0, 0, 0);
    }

    // ============================================================================================ withdrawals

    /**
     * The withdrawal goes to the companies told about the change, at the email each was told at (the second company's
     * owner email changed since), and not to the third company, which wasn't told (its owner was disabled then) even
     * though it could be now. Afterwards no reminder is sent.
     */
    @Test
    void aWithdrawal_tellsTheCompaniesThatWereTold_atTheEmailTheyWereToldAt() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date,
                "Notification 13/2027"));
        disableOwner(third);
        service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
        String newEmail = "changed-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        otherEmails.add(newEmail);
        jdbc.update("UPDATE company_user SET email = ? WHERE company_id = ? AND role = 'OWNER'", newEmail,
                second.id());
        enableOwner(third);
        deactivateRate(rateId);

        String summary = service.notifyWithdrawn(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);

        assertThat(summary).isEqualTo("Queued 2 emails.");
        PayrollChangeNotice withdrawal = notice(rateId, ChangeNoticeKind.WITHDRAWN).orElseThrow();
        assertThat(withdrawal.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(withdrawal.getCompaniesNotified()).isEqualTo(2);
        assertThat(withdrawal.getEffectiveFrom()).isEqualTo(date);
        Map<UUID, PayrollChangeNoticeRecipient> told = told(withdrawal);
        assertThat(told).containsOnlyKeys(first.id(), second.id());
        assertTold(told, first, email(first), 2);
        assertTold(told, second, email(second), 1);
        assertEmails(2, 2, 0);
        assertThat(emailsTo(newEmail)).isZero();

        assertThat(service.notifyWithdrawn(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId)).isEqualTo(summary);
        service.sendDueReminders(date.minusDays(3));

        assertThat(notice(rateId, ChangeNoticeKind.REMINDER)).as("no reminder after a withdrawal").isEmpty();
        assertEmails(2, 2, 0);
        awaitSent(email(second), "Withdrawn: Anytime Work: " + minimumWageTitle(rateId) + " from "
                + ChangeNoticeEmail.date(date));
    }

    // ============================================================================================ late notice

    @Test
    void aLateNotice_isToldWithItsOwnWording_andNeverReminded() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.lateNotice(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date,
                "Late notification 7/2027", null));

        assertThat(service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId)).isEqualTo("Queued 3 emails.");

        PayrollChangeNotice notice = notice(rateId, ChangeNoticeKind.CHANGE).orElseThrow();
        assertThat(notice.isLateNotice()).isTrue();
        assertThat(notice.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertEmails(1, 1, 1);

        service.sendDueReminders(date.minusDays(3));
        service.sendDueReminders(date.minusDays(1));

        assertThat(notice(rateId, ChangeNoticeKind.REMINDER)).as("a late notice is never reminded").isEmpty();
        assertEmails(1, 1, 1);
        awaitSent(email(third), "Anytime Work: " + minimumWageTitle(rateId) + " from " + ChangeNoticeEmail.date(date)
                + " (late government notice)");
    }

    // ============================================================================================== reminders

    /**
     * The reminder goes out once, inside the window (3 days before), to the companies affected then: the third
     * company's owner is active again and is reminded; the second company's vacancy now ends before the date, so it
     * isn't.
     */
    @Test
    void aReminder_goesOutOnceInTheWindow_toTheCompaniesAffectedThen() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date, null));
        disableOwner(third);
        service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
        enableOwner(third);
        jdbc.update("UPDATE vacancy SET end_date = ? WHERE id = ?", date.minusDays(1), secondsVacancy.vacancyId());

        service.sendDueReminders(date.minusDays(4));
        assertThat(notice(rateId, ChangeNoticeKind.REMINDER)).as("the window isn't open yet").isEmpty();

        service.sendDueReminders(date.minusDays(3));

        PayrollChangeNotice reminder = notice(rateId, ChangeNoticeKind.REMINDER).orElseThrow();
        assertThat(reminder.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(reminder.isLateNotice()).isFalse();
        assertThat(reminder.getEffectiveFrom()).isEqualTo(date);
        assertThat(reminder.getCompaniesNotified()).isEqualTo(2);
        assertThat(reminder.getLastSummary()).isEqualTo("Queued 2 emails.");
        Map<UUID, PayrollChangeNoticeRecipient> told = told(reminder);
        assertThat(told).containsOnlyKeys(first.id(), third.id());
        assertTold(told, first, email(first), 2);
        assertTold(told, third, email(third), 1);
        assertEmails(2, 1, 1);

        service.sendDueReminders(date.minusDays(2));
        service.sendDueReminders(date.minusDays(3));

        assertThat(count("SELECT count(*) FROM payroll_change_notice WHERE source_id = ? AND notice_kind = 'REMINDER'",
                rateId)).as("one reminder").isOne();
        assertEmails(2, 1, 1);
        awaitSent(email(third), "Reminder: Anytime Work: " + minimumWageTitle(rateId) + " from "
                + ChangeNoticeEmail.date(date));
    }

    /**
     * A change saved inside the window was just announced: no reminder. The day is counted in India: 02:00 IST on the
     * day the window opens is still the evening before in UTC, and is inside. Saved the evening before the window, it
     * is reminded.
     */
    @Test
    void aChangeSavedInsideTheWindow_isNotReminded() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date, null));
        service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
        UUID changeId = notice(rateId, ChangeNoticeKind.CHANGE).orElseThrow().getId();
        moveCreatedAt(changeId, date.minusDays(3).atTime(2, 0).atZone(IST).toOffsetDateTime());

        service.sendDueReminders(date.minusDays(3));
        service.sendDueReminders(date.minusDays(1));

        assertThat(notice(rateId, ChangeNoticeKind.REMINDER)).isEmpty();
        assertEmails(1, 1, 1);

        moveCreatedAt(changeId, date.minusDays(4).atTime(23, 0).atZone(IST).toOffsetDateTime());
        service.sendDueReminders(date.minusDays(3));

        assertThat(notice(rateId, ChangeNoticeKind.REMINDER)).hasValueSatisfying(reminder ->
                assertThat(reminder.getCompaniesNotified()).isEqualTo(3));
        assertEmails(2, 2, 2);
    }

    /**
     * A reminder a failed run left PENDING (the first company was reminded before the failure) is finished by the next
     * run while its change is still ahead: the other companies are reminded, the first isn't emailed again.
     */
    @Test
    void aReminderLeftUnfinished_isFinishedByTheNextRun_whileItsChangeIsAhead() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date, null));
        service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
        UUID reminderId = unfinishedReminder(rateId, date, first);

        service.sendDueReminders(date.minusDays(1));

        PayrollChangeNotice reminder = notices.findById(reminderId).orElseThrow();
        assertThat(reminder.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(reminder.getLastSummary()).isEqualTo("Queued 2 emails; 1 company was already told.");
        assertThat(reminder.getCompaniesNotified()).isEqualTo(3);
        assertThat(told(reminder)).containsOnlyKeys(first.id(), second.id(), third.id());
        assertEmails(1, 2, 2);
    }

    /**
     * Once its change has started, no run would finish a reminder left PENDING (a reminder goes out only before the
     * date): the first run on or after the date closes it, with the companies it had told, queues nothing, and counts
     * it in the run's line. The next run doesn't count it again. (The runs close every such reminder in the database,
     * so the counts expected are read first.)
     */
    @Test
    void aReminderLeftUnfinished_isClosedOnceItsChangeHasStarted() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date, null));
        service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
        UUID reminderId = unfinishedReminder(rateId, date, first);
        int unfinished = unfinishedReminders(date);
        assertThat(unfinished).as("this test's reminder at least").isPositive();

        String run = service.sendDueReminders(date);

        assertThat(run).endsWith("; " + unfinished + " unfinished reminder(s) closed because their change has started");
        PayrollChangeNotice reminder = notices.findById(reminderId).orElseThrow();
        assertThat(reminder.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(reminder.getCompletedAt()).isNotNull();
        assertThat(reminder.getLastSummary()).isEqualTo(ChangeNoticeService.CLOSED_STARTED);
        assertThat(reminder.getCompaniesNotified()).as("the companies it had told").isOne();
        assertThat(told(reminder)).containsOnlyKeys(first.id());
        assertEmails(1, 1, 1);

        int stillUnfinished = unfinishedReminders(date.plusDays(1));
        assertThat(service.sendDueReminders(date.plusDays(1))).as("the closed reminder isn't counted again")
                .endsWith("; " + stillUnfinished + " unfinished reminder(s) closed because their change has started");
        assertThat(notices.findById(reminderId).orElseThrow().getLastSummary())
                .isEqualTo(ChangeNoticeService.CLOSED_STARTED);
        assertEmails(1, 1, 1);
    }

    /**
     * A reminder a failed run left PENDING is closed by the change's withdrawal, under the change notice's lock: no run
     * would finish it now. The withdrawal goes to the companies the change notice told and to the one the reminder
     * told (the third, whose owner was disabled at the change notice).
     */
    @Test
    void aReminderLeftUnfinished_isClosedByTheWithdrawal() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date, null));
        disableOwner(third);
        service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
        enableOwner(third);
        UUID reminderId = unfinishedReminder(rateId, date, third);
        deactivateRate(rateId);

        String summary = service.notifyWithdrawn(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);

        PayrollChangeNotice reminder = notices.findById(reminderId).orElseThrow();
        assertThat(reminder.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(reminder.getCompletedAt()).isNotNull();
        assertThat(reminder.getLastSummary()).isEqualTo(ChangeNoticeService.CLOSED_WITHDRAWN);
        assertThat(reminder.getCompaniesNotified()).as("the companies it had told").isOne();
        assertThat(summary).isEqualTo("Queued 3 emails.");
        PayrollChangeNotice withdrawal = notice(rateId, ChangeNoticeKind.WITHDRAWN).orElseThrow();
        assertThat(withdrawal.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(told(withdrawal)).containsOnlyKeys(first.id(), second.id(), third.id());
        assertEmails(2, 2, 1);

        service.sendDueReminders(date.minusDays(1));
        assertThat(notices.findById(reminderId).orElseThrow().getLastSummary()).as("a closed reminder stays closed")
                .isEqualTo(ChangeNoticeService.CLOSED_WITHDRAWN);
        assertEmails(2, 2, 1);
    }

    /**
     * A company reached after its notice was finished by another run (the outbox resending an event while the first
     * copy still runs) is told nothing: the notice is read under its lock, and a DONE notice adds no recipient and
     * queues no email, be it the CHANGE notice, its REMINDER or its WITHDRAWN notice.
     */
    @Test
    void aCompanyReachedAfterItsNoticeIsDone_isToldNothing() {
        LocalDate date = farDate();
        UUID rateId = saveRate(MinimumWageRate.scheduled(stateId, skillCategoryId, NEW_MINIMUM_WAGE, date, null));
        disableOwner(third);
        service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
        service.sendDueReminders(date.minusDays(3));
        PayrollChangeNotice change = notice(rateId, ChangeNoticeKind.CHANGE).orElseThrow();
        PayrollChangeNotice reminder = notice(rateId, ChangeNoticeKind.REMINDER).orElseThrow();
        assertThat(change.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(reminder.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        Recipient reachedLate = new Recipient(third.id(), owners.get(third.id()).companyName(), email(third), 1);
        Map<String, Object> variables = Map.of("subject", "Never sent");

        assertThat(writer.queue(change.getId(), change.getId(), reachedLate, variables))
                .isEqualTo(Outcome.ALREADY_TOLD);
        assertThat(writer.queue(reminder.getId(), change.getId(), reachedLate, variables))
                .isEqualTo(Outcome.ALREADY_TOLD);
        deactivateRate(rateId);
        service.notifyWithdrawn(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId);
        PayrollChangeNotice withdrawal = notice(rateId, ChangeNoticeKind.WITHDRAWN).orElseThrow();
        assertThat(withdrawal.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(writer.queue(withdrawal.getId(), null, reachedLate, variables)).isEqualTo(Outcome.ALREADY_TOLD);

        for (PayrollChangeNotice done : List.of(change, reminder, withdrawal)) {
            assertThat(told(done)).as("%s", done.getNoticeKind()).containsOnlyKeys(first.id(), second.id());
            assertThat(notices.findById(done.getId()).orElseThrow().getCompaniesNotified()).isEqualTo(2);
        }
        assertEmails(3, 3, 0);
    }

    // ===================================================================================== through the services

    /**
     * A statutory change saved through the real service: the listener tells the companies once the save commits (a
     * re-run adds nothing); cancelled through the real service, the listener tells the same companies it is
     * withdrawn. Other companies with far-future vacancies may be told too, so only this class's companies are
     * counted exactly.
     */
    @Test
    void aStatutoryChange_savedAndCancelled_isToldAndThenWithdrawn_byTheListener() {
        LocalDate date = farDate();
        StatutoryCategoryView category = statutory.listCategories(date).stream()
                .filter(c -> STATUTORY_CATEGORY.equals(c.code()))
                .findFirst().orElseThrow(() -> new IllegalStateException("No ESIC category (V68 seeds it)"));
        StatutoryVersionView inForce = category.inForce();

        StatutoryChangeResult saved = statutory.changeFromDate(category.id(), new StatutoryProposal(date, false,
                "Change notice integration test", raisedRate(inForce)));
        UUID versionId = saved.version().id();
        statutoryVersionIds.add(versionId);
        sources.add(versionId);

        assertThat(awaitListener(ChangeNoticeListener.SAVED_ID, versionId)).isEqualTo("COMPLETED");
        PayrollChangeNotice change = notice(ChangeSourceKind.STATUTORY_VERSION, versionId, ChangeNoticeKind.CHANGE)
                .orElseThrow();
        assertThat(change.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(change.getTitle()).isEqualTo("Statutory change: " + category.name());
        assertThat(change.getEffectiveFrom()).isEqualTo(date);
        assertThat(change.isLateNotice()).isFalse();
        Map<UUID, PayrollChangeNoticeRecipient> told = told(change);
        assertThat(told).containsKeys(first.id(), second.id(), third.id());
        assertThat(change.getCompaniesNotified()).isEqualTo(told.size());
        assertTold(told, first, email(first), 2);
        assertTold(told, second, email(second), 1);
        assertTold(told, third, email(third), 1);
        assertEmails(1, 1, 1);
        assertThat(emailsTo(email(first), "Change notice integration test")).as("a statutory change's reason is sent")
                .isOne();

        assertThat(service.notifyChange(ChangeSourceKind.STATUTORY_VERSION, versionId))
                .as("a re-run returns the done notice's summary").isEqualTo(change.getLastSummary());
        assertEmails(1, 1, 1);

        statutory.cancelFutureVersion(category.id(), versionId);

        assertThat(awaitListener(ChangeNoticeListener.WITHDRAWN_ID, versionId)).isEqualTo("COMPLETED");
        PayrollChangeNotice withdrawal = notice(ChangeSourceKind.STATUTORY_VERSION, versionId,
                ChangeNoticeKind.WITHDRAWN).orElseThrow();
        assertThat(withdrawal.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(told(withdrawal).keySet()).as("the same companies").isEqualTo(told.keySet());
        assertEmails(2, 2, 2);
        awaitSent(email(first), "Withdrawn: Anytime Work: Statutory change: " + category.name() + " from "
                + ChangeNoticeEmail.date(date));
    }

    /**
     * A Payroll Settings change that reaches every running vacancy, scheduled through the real service: the listener
     * tells the companies, and the email leaves the reason out (a Payroll Settings reason is internal, kept for the
     * audit trail), unlike a statutory or minimum wage change's. Other companies with far-future vacancies may be told
     * too, so only this class's companies are counted exactly.
     */
    @Test
    void aSettingChange_isToldWithoutItsReason_byTheListener() {
        LocalDate date = farDate();
        PayrollSettingKey key = PayrollSettingKey.GST_PERCENT;
        SettingValue before = settingReader.valueOn(key, date).orElse(null);
        String value = before instanceof SettingValue.NumberValue number
                && number.number().compareTo(new BigDecimal("20")) == 0 ? "21" : "20";
        String reason = "Internal settings note " + UUID.randomUUID().toString().substring(0, 8);

        settings.schedule(new ScheduleSettingChangeCommand(key, json.readTree(value), date, reason));

        UUID settingId = jdbc.queryForObject("SELECT id FROM payroll_setting WHERE setting_key = ? "
                + "AND effective_from = ? AND reason = ?", UUID.class, key.name(), date, reason);
        settingIds.add(settingId);
        sources.add(settingId);
        assertThat(awaitListener(ChangeNoticeListener.SAVED_ID, settingId)).isEqualTo("COMPLETED");
        PayrollChangeNotice change = notice(ChangeSourceKind.PAYROLL_SETTING, settingId, ChangeNoticeKind.CHANGE)
                .orElseThrow();
        assertThat(change.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(told(change)).containsKeys(first.id(), second.id(), third.id());
        assertEmails(1, 1, 1);
        assertThat(factsReader.read(ChangeSourceKind.PAYROLL_SETTING, settingId)).hasValueSatisfying(facts ->
                assertThat(facts.reason()).as("what the notice says: no reason").isNull());
        assertThat(count("SELECT count(*) FROM event_publication WHERE event_type = ? AND serialized_event LIKE ?",
                EMAIL_EVENT, "%" + reason + "%")).as("the reason is in no email").isZero();
    }

    /**
     * A setting used only for new vacancies (scope NONE): the save publishes nothing, and no notice is ever
     * written.
     */
    @Test
    void aSettingThatReachesNoRunningVacancy_isNeverTold() {
        LocalDate date = farDate();
        PayrollSettingKey key = PayrollSettingKey.TRIAL_MAX_DAYS_SALARY;
        SettingValue before = settingReader.valueOn(key, date).orElse(null);
        String value = before instanceof SettingValue.NumberValue number
                && number.number().compareTo(new BigDecimal("3")) == 0 ? "4" : "3";
        String reason = "Change notice IT " + UUID.randomUUID().toString().substring(0, 8);

        settings.schedule(new ScheduleSettingChangeCommand(key, json.readTree(value), date, reason));

        UUID settingId = jdbc.queryForObject("SELECT id FROM payroll_setting WHERE setting_key = ? "
                + "AND effective_from = ? AND reason = ?", UUID.class, key.name(), date, reason);
        settingIds.add(settingId);
        sources.add(settingId);
        assertThat(count("SELECT count(*) FROM event_publication WHERE listener_id LIKE 'payroll.change-notice.%' "
                + "AND serialized_event LIKE ?", "%" + settingId + "%")).as("no event published").isZero();
        assertThat(service.notifyChange(ChangeSourceKind.PAYROLL_SETTING, settingId))
                .isEqualTo(ChangeNoticeService.NOT_TOLD);
        assertThat(service.notifyWithdrawn(ChangeSourceKind.PAYROLL_SETTING, settingId))
                .isEqualTo(ChangeNoticeService.NOT_TOLD);
        assertThat(count("SELECT count(*) FROM payroll_change_notice WHERE source_id = ?", settingId)).isZero();
        assertEmails(0, 0, 0);
    }

    @Test
    void aChangeThatNoLongerExists_isSkipped_andNothingIsWritten() {
        UUID gone = UUID.randomUUID();
        sources.add(gone);

        assertThat(service.notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, gone))
                .isEqualTo(ChangeNoticeService.SOURCE_GONE);
        assertThat(service.notifyChange(ChangeSourceKind.STATUTORY_VERSION, gone))
                .isEqualTo(ChangeNoticeService.SOURCE_GONE);
        assertThat(service.notifyWithdrawn(ChangeSourceKind.PAYROLL_SETTING, gone))
                .isEqualTo(ChangeNoticeService.SOURCE_GONE);
        assertThat(count("SELECT count(*) FROM payroll_change_notice WHERE source_id = ?", gone)).isZero();
    }

    // ================================================================================================ helpers

    /** A Daily vacancy of {@code company} with its own worker, running from today to {@link #farEnd}. */
    private Assignment dailyVacancy(Company company) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, PAY_RATE, today, farEnd, false, null, null,
                false);
    }

    /** A date of its own for the test's change, far after today and well before {@link #farEnd}. */
    private LocalDate farDate() {
        return today.plusDays(2_000 + ThreadLocalRandom.current().nextInt(7_000));
    }

    private UUID saveRate(MinimumWageRate rate) {
        UUID id = minimumWageRates.saveAndFlush(rate).getId();
        rateIds.add(id);
        sources.add(id);
        return id;
    }

    /** Switches the rate off, the way cancelling a future rate does (without the event: the test calls the service). */
    private void deactivateRate(UUID rateId) {
        MinimumWageRate rate = minimumWageRates.findById(rateId).orElseThrow();
        rate.deactivate();
        minimumWageRates.saveAndFlush(rate);
    }

    private String minimumWageTitle(UUID rateId) {
        var rate = minimumWages.details(rateId).orElseThrow();
        return "Minimum wage change: " + rate.stateName() + " · " + rate.skillCategoryName();
    }

    /** The version in force with the employee's ESIC rate 0.05 points higher. */
    private static StatutorySnapshot raisedRate(StatutoryVersionView inForce) {
        List<StatutorySnapshot.Row> rows = inForce.rows().stream()
                .map(r -> new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                        STATUTORY_ROW.equals(r.name()) ? r.ratePercent().add(new BigDecimal("0.05")) : r.ratePercent(),
                        r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding()))
                .toList();
        assertThat(rows).as("the version in force has an \"%s\" row", STATUTORY_ROW)
                .anyMatch(r -> STATUTORY_ROW.equals(r.name()));
        return new StatutorySnapshot(inForce.categoryActive(), inForce.eligibilityRule(), inForce.wageLimit(),
                inForce.eligibilityPeriod(), inForce.applyFiftyPercentRule(), rows);
    }

    private void disableOwner(Company company) {
        jdbc.update("UPDATE company_user SET status = 'DISABLED' WHERE company_id = ? AND role = 'OWNER'",
                company.id());
    }

    private void enableOwner(Company company) {
        jdbc.update("UPDATE company_user SET status = 'ACTIVE' WHERE company_id = ? AND role = 'OWNER'", company.id());
    }

    private void moveCreatedAt(UUID noticeId, OffsetDateTime createdAt) {
        jdbc.update("UPDATE payroll_change_notice SET created_at = ? WHERE id = ?", createdAt, noticeId);
    }

    /**
     * The rate's REMINDER notice as a run that failed for a company leaves it: PENDING, with {@code toldFirst}
     * reminded before the failure (its recipient row; no email is queued here).
     */
    private UUID unfinishedReminder(UUID rateId, LocalDate date, Company toldFirst) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO payroll_change_notice (id, source_kind, source_id, notice_kind, effective_from, "
                        + "late_notice, title, status, companies_notified, last_summary, created_at, updated_at, "
                        + "created_by, version) VALUES (?, 'MINIMUM_WAGE_RATE', ?, 'REMINDER', ?, FALSE, ?, 'PENDING', "
                        + "1, ?, now(), now(), 'system', 0)", id, rateId, date, minimumWageTitle(rateId),
                "Queued 1 email; 1 failed and will be tried again.");
        jdbc.update("INSERT INTO payroll_change_notice_recipient (id, notice_id, company_id, company_name, email, "
                        + "vacancy_count, queued_at, created_at, updated_at, created_by, version) "
                        + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 1, now(), now(), now(), 'system', 0)", id,
                toldFirst.id(), owners.get(toldFirst.id()).companyName(), email(toldFirst));
        return id;
    }

    /** The REMINDER notices still PENDING whose change starts by {@code upTo}, in the whole database. */
    private int unfinishedReminders(LocalDate upTo) {
        return count("SELECT count(*) FROM payroll_change_notice WHERE notice_kind = 'REMINDER' AND status = 'PENDING' "
                + "AND effective_from <= ?", upTo);
    }

    private Optional<PayrollChangeNotice> notice(UUID rateId, ChangeNoticeKind kind) {
        return notice(ChangeSourceKind.MINIMUM_WAGE_RATE, rateId, kind);
    }

    private Optional<PayrollChangeNotice> notice(ChangeSourceKind sourceKind, UUID sourceId, ChangeNoticeKind kind) {
        return notices.findBySourceKindAndSourceIdAndNoticeKind(sourceKind, sourceId, kind);
    }

    /** The notice's recipient rows by company. */
    private Map<UUID, PayrollChangeNoticeRecipient> told(PayrollChangeNotice notice) {
        Map<UUID, PayrollChangeNoticeRecipient> byCompany = new LinkedHashMap<>();
        recipients.findByNoticeIdOrderByCompanyNameAscCompanyIdAsc(notice.getId())
                .forEach(r -> byCompany.put(r.getCompanyId(), r));
        return byCompany;
    }

    private void assertTold(Map<UUID, PayrollChangeNoticeRecipient> told, Company company, String email,
                            int vacancyCount) {
        PayrollChangeNoticeRecipient recipient = told.get(company.id());
        assertThat(recipient).as("a recipient row for company %s", company.id()).isNotNull();
        assertThat(recipient.getEmail()).isEqualTo(email);
        assertThat(recipient.getCompanyName()).isEqualTo(owners.get(company.id()).companyName());
        assertThat(recipient.getVacancyCount()).as("the company's affected vacancies").isEqualTo(vacancyCount);
        assertThat(recipient.getQueuedAt()).isNotNull();
    }

    /** The change-notice emails queued, in all, to each class company's owner (at the email the class started with). */
    private void assertEmails(int toFirst, int toSecond, int toThird) {
        assertThat(emailsTo(email(first))).as("emails to the first company").isEqualTo(toFirst);
        assertThat(emailsTo(email(second))).as("emails to the second company").isEqualTo(toSecond);
        assertThat(emailsTo(email(third))).as("emails to the third company").isEqualTo(toThird);
    }

    /** The change-notice emails queued in the outbox to {@code email}. */
    private int emailsTo(String email) {
        return count("SELECT count(*) FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? "
                + "AND serialized_event LIKE ?", EMAIL_EVENT, "%" + ChangeNoticeEmail.TEMPLATE_CODE + "%",
                "%\"" + email + "\"%");
    }

    /** The change-notice emails queued in the outbox to {@code email} whose variables contain {@code text}. */
    private int emailsTo(String email, String text) {
        return count("SELECT count(*) FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? "
                + "AND serialized_event LIKE ? AND serialized_event LIKE ?", EMAIL_EVENT,
                "%" + ChangeNoticeEmail.TEMPLATE_CODE + "%", "%\"" + email + "\"%", "%" + text + "%");
    }

    /** Waits until the email to {@code email} with this subject was rendered and sent (the dev log sender). */
    private void awaitSent(String email, String subject) {
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(200)).untilAsserted(() ->
                assertThat(notificationLogs.findByRecipientOrderByCreatedAtDesc(email)).anySatisfy(log -> {
                    assertThat(log.getTemplateCode()).isEqualTo(ChangeNoticeEmail.TEMPLATE_CODE);
                    assertThat(log.getSubject()).isEqualTo(subject);
                    assertThat(log.getStatus()).isEqualTo(NotificationStatus.SENT);
                }));
    }

    /**
     * Waits until the listener {@code listenerId} attempted the one publication about {@code sourceId}, and returns
     * its status: COMPLETED, or FAILED when the call threw.
     */
    private String awaitListener(String listenerId, UUID sourceId) {
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> count("SELECT count(*) "
                + "FROM event_publication WHERE listener_id = ? AND serialized_event LIKE ? AND " + ON_THEIR_WAY,
                listenerId, "%" + sourceId + "%") == 0);
        List<String> statuses = jdbc.queryForList("SELECT status FROM event_publication WHERE listener_id = ? "
                + "AND serialized_event LIKE ?", String.class, listenerId, "%" + sourceId + "%");
        assertThat(statuses).as("the one %s publication about %s", listenerId, sourceId).hasSize(1);
        return statuses.get(0);
    }

    private String email(Company company) {
        return owners.get(company.id()).ownerEmail();
    }

    private List<String> allEmails() {
        List<String> emails = new ArrayList<>(owners.values().stream().map(CompanyNoticeContact::ownerEmail).toList());
        emails.addAll(otherEmails);
        return emails;
    }

    private int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }
}
