package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanyNoticeContact;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.notification.domain.NotificationLogRepository;
import in.anytimework.atwbackend.notification.domain.NotificationStatus;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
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
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.application.BreakLockCommand;
import in.anytimework.atwbackend.payroll.paystructure.application.MovePayTermsCommand;
import in.anytimework.atwbackend.payroll.paystructure.application.PayChangeResultView;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureDraftService;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureVersionView;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayChangeService;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayTermsServiceImpl;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayTermsView;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The change notices of a Super Admin's pay terms change (payroll redesign step 2e, spec section 8 T2): saving a move
 * or a lock break tells the owner of each company whose running vacancy it changes, once per company, with the
 * change's title and plain lines and never its reason (internal); cancelling it before its date tells the same
 * companies it is withdrawn.
 *
 * <ul>
 *   <li>A move of the whole Daily type to a newer version: one CHANGE notice for {@code VACANCY_PAY_CHANGE}, one
 *       recipient row and one email per company (two vacancies at one company still make one email, counted 2), the
 *       title "Pay terms change: Daily Pay Structure version n" and the move's two lines; its cancel sends a
 *       WITHDRAWN notice to the same companies.</li>
 *   <li>A lock break of Overtime Pay on one vacancy: the notice goes to that vacancy's company only, titled with its
 *       vacancy code, with one line for the value and one for the "starts after" hours; its cancel is withdrawn to
 *       that company.</li>
 * </ul>
 *
 * <p><b>How.</b> {@link CreditTestFixture} creates, once for the class, two companies with active owners and three
 * Daily vacancies (two at the first company), each with one worker, running from today far into the future. A move
 * needs a newer Pay Structure version, so the class activates a copy of the Daily Pay Structure's latest version from
 * a date 45 days ahead (or the day after the latest version's start, when that is later): the vacancies, published
 * before it, stay on the version in force today. The class removes that version at the end and puts the structure row
 * back as it was. The changes are saved and cancelled through the real {@link VacancyPayChangeService}, and the
 * listener sends the notices after each commit, as in production. "Queued" emails are the
 * {@code EmailRequestedEvent} publications in the outbox ({@code event_publication}, with the email's variables), and
 * the delivered ones the {@code notification_log} rows the dev log sender leaves. The tests commit; each deletes its
 * change (workers to tell, periods, the change row), notices, publications and logs afterwards, and the class deletes
 * the version, the fixture's data and its admin at the end.</p>
 *
 * <p>A move of the whole Daily type reaches every running Daily vacancy on the Daily Pay Structure, so vacancies other
 * tests left in the database may move (and their companies be told) too: only this class's companies are counted
 * exactly, and the clean-up deletes whatever the change wrote for them.</p>
 *
 * <p>The change-notice switch ({@code atw.payroll.change-notices.enabled}) is on for this class with the same property
 * as {@link ChangeNoticeServiceIntegrationTest}, so the two share one Spring context; the test profile has it off.</p>
 */
@SpringBootTest(properties = "atw.payroll.change-notices.enabled=true")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VacancyPayChangeNoticeIntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final String ON_THEIR_WAY = "status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')";
    private static final String EMAIL_EVENT = "in.anytimework.atwbackend.notification.application.EmailRequestedEvent";
    /** Above the fixture's minimum wage of 300 a day, as in {@link ChangeNoticeServiceIntegrationTest}. */
    private static final BigDecimal PAY_RATE = new BigDecimal("500.00");
    private static final String SUPER_ADMIN = "SUPER_ADMIN";
    /** The Pay Structure's child tables, children first: the order the test version's rows are deleted in. */
    private static final List<String> CHILD_TABLES = List.of(
            "pay_component_base_item",
            "pay_structure_component_statutory",
            "pay_structure_statutory_category",
            "pay_structure_component",
            "pay_structure_version",
            "pay_component");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private PayStructureDraftService draftService;
    @Autowired
    private VacancyPayChangeService payChanges;
    @Autowired
    private VacancyPayTermsServiceImpl payTerms;
    @Autowired
    private ChangeFactsReader factsReader;
    @Autowired
    private PayrollChangeNoticeRepository notices;
    @Autowired
    private PayrollChangeNoticeRecipientRepository recipients;
    @Autowired
    private CompanyLookupService companies;
    @Autowired
    private NotificationLogRepository notificationLogs;

    private CreditTestFixture fx;
    private LocalDate today;
    private Company first;
    private Company second;
    /** The class's three Daily vacancies: two of {@link #first}, then {@link #secondsVacancy}. */
    private final List<Assignment> vacancies = new ArrayList<>();
    private Assignment secondsVacancy;
    /** Each company's owner as the class started: name and email. */
    private final Map<UUID, CompanyNoticeContact> owners = new LinkedHashMap<>();
    /** The Super Admin who saves and cancels the changes (the change rows name a real admin). */
    private UUID superAdminId;

    /** The Daily Pay Structure and its row as the class found it, put back at the end. */
    private UUID dailyStructureId;
    private Map<String, Object> dailyStructureRow;
    /** The ids already in each child table before the class's version: every other row is the version's. */
    private final Map<String, Set<UUID>> childIdsBefore = new LinkedHashMap<>();
    /** The newer Daily version the move goes to, active from {@link #moveDate}. */
    private UUID targetVersionId;
    private int targetVersionNo;
    private LocalDate moveDate;

    /** The changes the current test saved; deleted after it. */
    private final Set<UUID> changeIds = new LinkedHashSet<>();

    @BeforeAll
    void createData() {
        today = LocalDate.now(clock);
        String unique = unique();
        superAdminId = adminUsers.save(new AdminUser("pay-change-notice-it-" + unique, "pay-change-notice-it-" + unique
                + "@example.com", passwordEncoder.encode("Whatever@123"), "Pay Change Notice IT", null, true, false))
                .getId();
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        first = fx.company();
        second = fx.newCompany();
        LocalDate farEnd = today.plusDays(10_000);
        vacancies.add(dailyVacancy(first, farEnd));
        vacancies.add(dailyVacancy(first, farEnd));
        secondsVacancy = dailyVacancy(second, farEnd);
        vacancies.add(secondsVacancy);
        owners.putAll(companies.noticeContacts(List.of(first.id(), second.id())));
        assertThat(owners).as("each company has an active owner to email").hasSize(2);

        activateTargetVersion();
    }

    @AfterEach
    void deleteTheTestsChanges() {
        try {
            for (UUID changeId : changeIds) {
                await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> count("SELECT count(*) "
                        + "FROM event_publication WHERE listener_id LIKE 'payroll.change-notice.%' "
                        + "AND serialized_event LIKE ? AND " + ON_THEIR_WAY, "%" + changeId + "%") == 0);
            }
            Set<String> emails = new LinkedHashSet<>(ownerEmails());
            emails.addAll(toldEmails().keySet());
            for (String email : emails) {
                await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> count("SELECT count(*) "
                        + "FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? AND "
                        + ON_THEIR_WAY, EMAIL_EVENT, "%\"" + email + "\"%") == 0);
            }
        } finally {
            deleteChanges();
        }
    }

    @AfterAll
    void deleteData() {
        try {
            changeIds.addAll(leftoverChanges());
            deleteChanges();
        } finally {
            try {
                removeTargetVersion();
            } finally {
                try {
                    if (fx != null) {
                        try {
                            fx.cleanUp();
                        } finally {
                            fx.deleteMasterData();
                        }
                    }
                } finally {
                    if (superAdminId != null) {
                        jdbc.update("DELETE FROM admin_user WHERE id = ?", superAdminId);
                    }
                }
            }
        }
    }

    // ================================================================================================== a move

    /**
     * A move of every running Daily vacancy to the newer version, saved through the real service: once the save
     * commits, the listener tells each company once, with how many of its vacancies move; the notice reads as the
     * move's title and lines and leaves the reason out. Cancelled through the real service, the listener tells the
     * same companies it is withdrawn.
     */
    @Test
    void aTypeMove_tellsEachCompanyOnce_andItsCancelTellsTheSameCompaniesItIsWithdrawn() {
        String reason = "Internal move note " + unique();

        PayChangeResultView saved = payChanges.move(new MovePayTermsCommand(VacancyPayChangeScope.TYPE, null,
                targetVersionId, moveDate, reason), superAdminId);
        UUID changeId = saved.changeId();
        changeIds.add(changeId);

        assertThat(saved.kind()).isEqualTo(VacancyPayChangeKind.MOVE);
        assertThat(saved.notes()).as("change notices are on here, and the date is weeks away").first()
                .isEqualTo("Company owners are emailed about the change and reminded 3 days before "
                        + PayText.date(moveDate) + ".");
        assertThat(count("SELECT count(*) FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ? "
                + "AND vacancy_id IN (?, ?, ?)", changeId, vacancies.get(0).vacancyId(), vacancies.get(1).vacancyId(),
                vacancies.get(2).vacancyId())).as("each of the class's vacancies moves").isEqualTo(3);
        assertThat(awaitListener(ChangeNoticeListener.SAVED_ID, changeId)).isEqualTo("COMPLETED");
        String title = "Pay terms change: Daily Pay Structure version " + targetVersionNo;
        String movedLine = "Your vacancies move to the Daily Pay Structure version " + targetVersionNo + ".";
        PayrollChangeNotice change = notice(changeId, ChangeNoticeKind.CHANGE).orElseThrow();
        assertThat(change.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(change.getTitle()).isEqualTo(title);
        assertThat(change.getEffectiveFrom()).isEqualTo(moveDate);
        assertThat(change.isLateNotice()).as("a pay terms change starts tomorrow or later").isFalse();
        Map<UUID, PayrollChangeNoticeRecipient> told = told(change);
        assertThat(told).containsKeys(first.id(), second.id());
        assertThat(change.getCompaniesNotified()).isEqualTo(told.size());
        assertTold(told, first, 2);
        assertTold(told, second, 1);
        assertThat(emailsTo(email(first))).as("one email for the first company's two vacancies").isOne();
        assertThat(emailsTo(email(second))).isOne();
        assertThat(emailsTo(email(first), movedLine)).as("the email lists the move's lines").isOne();
        assertThat(count("SELECT count(*) FROM event_publication WHERE event_type = ? AND serialized_event LIKE ?",
                EMAIL_EVENT, "%" + reason + "%")).as("the reason is internal: it is in no email").isZero();
        assertThat(factsReader.read(ChangeSourceKind.VACANCY_PAY_CHANGE, changeId)).hasValueSatisfying(facts -> {
            assertThat(facts.title()).isEqualTo(title);
            assertThat(facts.effectiveFrom()).isEqualTo(moveDate);
            assertThat(facts.changes()).containsExactly(movedLine, "Company values stay where version "
                    + targetVersionNo + " still allows them; otherwise its defaults apply.");
            assertThat(facts.reason()).as("what the notice says: no reason").isNull();
            assertThat(facts.live()).isTrue();
            assertThat(facts.lateNotice()).isFalse();
            assertThat(facts.notifiesCompanies()).isTrue();
            assertThat(facts.affected().scope()).isEqualTo(ChangeImpactService.PAY_CHANGE_SCOPE);
            assertThat(facts.affected().vacancies()).extracting(RunningVacancy::vacancyId)
                    .containsAll(vacancies.stream().map(Assignment::vacancyId).toList());
        });
        awaitSent(email(first), "Anytime Work: " + title + " from " + ChangeNoticeEmail.date(moveDate));

        payChanges.cancel(changeId, "Saved by mistake (notice test)", superAdminId);

        assertThat(awaitListener(ChangeNoticeListener.WITHDRAWN_ID, changeId)).isEqualTo("COMPLETED");
        PayrollChangeNotice withdrawal = notice(changeId, ChangeNoticeKind.WITHDRAWN).orElseThrow();
        assertThat(withdrawal.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(withdrawal.getTitle()).isEqualTo(title);
        Map<UUID, PayrollChangeNoticeRecipient> toldWithdrawn = told(withdrawal);
        assertThat(toldWithdrawn.keySet()).as("the same companies").isEqualTo(told.keySet());
        assertThat(toldWithdrawn.get(first.id()).getEmail()).isEqualTo(email(first));
        assertThat(emailsTo(email(first))).isEqualTo(2);
        assertThat(emailsTo(email(second))).isEqualTo(2);
        assertThat(factsReader.read(ChangeSourceKind.VACANCY_PAY_CHANGE, changeId)).hasValueSatisfying(facts ->
                assertThat(facts.live()).as("cancelled: the change no longer stands").isFalse());
        awaitSent(email(second), "Withdrawn: Anytime Work: " + title + " from " + ChangeNoticeEmail.date(moveDate));
    }

    // ================================================================================================== a lock break

    /**
     * A lock break of Overtime Pay (its value and its "starts after" hours) on the second company's vacancy, saved
     * through the real service: only that company is told, under the vacancy's code, with one line per changed part;
     * its cancel is withdrawn to that company only.
     */
    @Test
    void aLockBreak_tellsItsCompanyEachValueItChanges_andItsCancelTellsItItIsWithdrawn() {
        UUID vacancyId = secondsVacancy.vacancyId();
        VacancyPayTermsView.Value overtime = breakableOvertime(vacancyId);
        BigDecimal newValue = overtime.value().compareTo(overtime.companyMax()) == 0
                ? overtime.companyMin() : overtime.companyMax();
        int newHours = overtime.startsAfterHours().equals(overtime.startsAfterMin())
                ? overtime.startsAfterMax() : overtime.startsAfterMin();
        LocalDate date = today.plusDays(30);
        String reason = "Internal lock break note " + unique();

        PayChangeResultView saved = payChanges.breakLock(new BreakLockCommand(vacancyId, date, reason,
                List.of(new BreakLockCommand.Value(overtime.componentId(), newValue, newHours))), superAdminId);
        UUID changeId = saved.changeId();
        changeIds.add(changeId);

        assertThat(saved.kind()).isEqualTo(VacancyPayChangeKind.LOCK_BREAK);
        assertThat(saved.changed()).isOne();
        assertThat(saved.companiesToNotify()).isOne();
        assertThat(awaitListener(ChangeNoticeListener.SAVED_ID, changeId)).isEqualTo("COMPLETED");
        String code = jdbc.queryForObject("SELECT vacancy_code FROM vacancy WHERE id = ?", String.class, vacancyId);
        String title = "Pay terms change: " + code;
        List<String> lines = List.of(
                overtime.name() + ": " + plain(overtime.value()) + " → " + plain(newValue) + " "
                        + overtime.unitLabel(),
                overtime.name() + " starts after: " + overtime.startsAfterHours() + " h → " + newHours + " h");
        PayrollChangeNotice change = notice(changeId, ChangeNoticeKind.CHANGE).orElseThrow();
        assertThat(change.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(change.getTitle()).isEqualTo(title);
        assertThat(change.getEffectiveFrom()).isEqualTo(date);
        assertThat(change.isLateNotice()).isFalse();
        Map<UUID, PayrollChangeNoticeRecipient> told = told(change);
        assertThat(told).as("only the company of the one vacancy").containsOnlyKeys(second.id());
        assertTold(told, second, 1);
        assertThat(change.getCompaniesNotified()).isOne();
        assertThat(emailsTo(email(second))).isOne();
        assertThat(emailsTo(email(first))).isZero();
        assertThat(emailsTo(email(second), overtime.name() + " starts after: ")).as("the email lists the value lines")
                .isOne();
        assertThat(count("SELECT count(*) FROM event_publication WHERE event_type = ? AND serialized_event LIKE ?",
                EMAIL_EVENT, "%" + reason + "%")).as("the reason is internal: it is in no email").isZero();
        assertThat(factsReader.read(ChangeSourceKind.VACANCY_PAY_CHANGE, changeId)).hasValueSatisfying(facts -> {
            assertThat(facts.title()).isEqualTo(title);
            assertThat(facts.effectiveFrom()).isEqualTo(date);
            assertThat(facts.changes()).containsExactlyElementsOf(lines);
            assertThat(facts.reason()).isNull();
            assertThat(facts.live()).isTrue();
            assertThat(facts.affected().vacancies()).extracting(RunningVacancy::vacancyId).containsExactly(vacancyId);
        });
        awaitSent(email(second), "Anytime Work: " + title + " from " + ChangeNoticeEmail.date(date));

        payChanges.cancel(changeId, "Saved by mistake (notice test)", superAdminId);

        assertThat(awaitListener(ChangeNoticeListener.WITHDRAWN_ID, changeId)).isEqualTo("COMPLETED");
        PayrollChangeNotice withdrawal = notice(changeId, ChangeNoticeKind.WITHDRAWN).orElseThrow();
        assertThat(withdrawal.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(told(withdrawal)).containsOnlyKeys(second.id());
        assertThat(emailsTo(email(second))).isEqualTo(2);
        assertThat(emailsTo(email(first))).isZero();
        awaitSent(email(second), "Withdrawn: Anytime Work: " + title + " from " + ChangeNoticeEmail.date(date));
    }

    // ================================================================================================== helpers

    /** A Daily vacancy of {@code company} with its own worker, running from today to {@code end}. */
    private Assignment dailyVacancy(Company company, LocalDate end) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, PAY_RATE, today, end, false, null, null, false);
    }

    /**
     * Overtime Pay as the vacancy's last period holds it: the Daily seed's one value a lock break may change (a company
     * choice that isn't Festival Pay), with room to move both its value (1× to 3×) and its "starts after" hours (0 to
     * 4).
     */
    private VacancyPayTermsView.Value breakableOvertime(UUID vacancyId) {
        List<VacancyPayTermsView.Period> periods = payTerms.payTerms(vacancyId).periods();
        List<VacancyPayTermsView.Value> values = periods.get(periods.size() - 1).values();
        VacancyPayTermsView.Value overtime = values.stream()
                .filter(v -> v.breakable() && v.startsAfterMin() != null)
                .findFirst()
                .orElseThrow(() -> new AssertionError("The Daily seed's Overtime Pay should be breakable: " + values));
        assertThat(overtime.companyMin()).as("its value can move").isLessThan(overtime.companyMax());
        assertThat(overtime.startsAfterHours()).as("it has \"starts after\" hours").isNotNull();
        assertThat(overtime.startsAfterMin()).as("its hours can move").isLessThan(overtime.startsAfterMax());
        assertThat(overtime.unitLabel()).as("a unit label carries its own brackets").startsWith("(").endsWith(")");
        return overtime;
    }

    /** A value as the notice lines print it: no trailing zeros, never in exponent form. */
    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /**
     * Activates a copy of the Daily Pay Structure's latest version from {@link #moveDate}, signed in as the Super
     * Admin (Activate records who activated). The structure row and the child tables' ids are kept first, so
     * {@link #removeTargetVersion} can put everything back.
     */
    private void activateTargetVersion() {
        dailyStructureId = structures.findByVacancyTypeAndCompanyIdIsNullAndVacancyIdIsNull(PayStructureType.DAILY)
                .orElseThrow(() -> new IllegalStateException("No Daily Pay Structure (V69 seeds it)")).getId();
        dailyStructureRow = new LinkedHashMap<>(jdbc.queryForMap("SELECT * FROM pay_structure WHERE id = ?",
                dailyStructureId));
        for (String table : CHILD_TABLES) {
            childIdsBefore.put(table, new HashSet<>(jdbc.queryForList("SELECT id FROM " + table, UUID.class)));
        }
        LocalDate latestStart = jdbc.queryForObject("SELECT max(effective_from) FROM pay_structure_version "
                + "WHERE pay_structure_id = ? AND state = 'ACTIVE'", LocalDate.class, dailyStructureId);
        LocalDate earliest = today.plusDays(45);
        moveDate = latestStart == null || latestStart.isBefore(earliest) ? earliest : latestStart.plusDays(1);
        asSuperAdmin(() -> {
            PayStructureVersionView draft = draftService.startDraft(dailyStructureId, revision()).draft();
            targetVersionId = draft.versionId();
            targetVersionNo = draft.versionNo();
            draftService.activate(dailyStructureId, moveDate, "Pay terms change notice test", revision());
        });
    }

    /** Deletes the class's version (every child-table row that wasn't there before) and puts the structure row back. */
    private void removeTargetVersion() {
        if (dailyStructureRow == null) {
            return;
        }
        for (String table : CHILD_TABLES) {
            Set<UUID> before = childIdsBefore.get(table);
            if (before == null) {
                continue;
            }
            for (UUID id : jdbc.queryForList("SELECT id FROM " + table, UUID.class)) {
                if (!before.contains(id)) {
                    jdbc.update("DELETE FROM " + table + " WHERE id = ?", id);
                }
            }
        }
        List<String> columns = dailyStructureRow.keySet().stream().filter(c -> !c.equals("id")).toList();
        String sql = "UPDATE pay_structure SET " + columns.stream().map(c -> c + " = ?")
                .collect(Collectors.joining(", ")) + " WHERE id = ?";
        Object[] args = Stream.concat(columns.stream().map(dailyStructureRow::get), Stream.of(dailyStructureId))
                .toArray();
        jdbc.update(sql, args);
    }

    /**
     * Deletes what the tracked changes wrote: the emails (every change-notice email to the class's owners; to another
     * company told, only those under one of the changes' titles), the notices and their publications, then each
     * change, children first (V89's keys are RESTRICT, and the fixture's clean-up doesn't know these tables).
     */
    private void deleteChanges() {
        try {
            for (String email : ownerEmails()) {
                jdbc.update("DELETE FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? "
                        + "AND serialized_event LIKE ?", EMAIL_EVENT, "%" + ChangeNoticeEmail.TEMPLATE_CODE + "%",
                        "%\"" + email + "\"%");
                jdbc.update("DELETE FROM notification_log WHERE recipient = ? AND template_code = ?", email,
                        ChangeNoticeEmail.TEMPLATE_CODE);
            }
            toldEmails().forEach((email, titles) -> titles.forEach(title -> {
                jdbc.update("DELETE FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? "
                        + "AND serialized_event LIKE ?", EMAIL_EVENT, "%\"" + email + "\"%", "%" + title + "%");
                jdbc.update("DELETE FROM notification_log WHERE recipient = ? AND template_code = ? "
                        + "AND subject LIKE ?", email, ChangeNoticeEmail.TEMPLATE_CODE, "%" + title + "%");
            }));
        } finally {
            for (UUID changeId : changeIds) {
                jdbc.update("DELETE FROM payroll_change_notice_recipient WHERE notice_id IN "
                        + "(SELECT id FROM payroll_change_notice WHERE source_id = ?)", changeId);
                jdbc.update("DELETE FROM payroll_change_notice WHERE source_id = ?", changeId);
                jdbc.update("DELETE FROM event_publication WHERE listener_id LIKE 'payroll.change-notice.%' "
                        + "AND serialized_event LIKE ?", "%" + changeId + "%");
                jdbc.update("DELETE FROM vacancy_pay_change_worker WHERE vacancy_pay_change_id = ?", changeId);
                jdbc.update("DELETE FROM vacancy_pay_component_value WHERE vacancy_pay_structure_id IN "
                        + "(SELECT id FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ?)", changeId);
                jdbc.update("DELETE FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ?", changeId);
                jdbc.update("DELETE FROM vacancy_pay_change WHERE id = ?", changeId);
            }
            changeIds.clear();
        }
    }

    /** Changes a failed test may have left: any that touched the class's vacancies or moved to its version. */
    private Set<UUID> leftoverChanges() {
        Set<UUID> ids = new LinkedHashSet<>();
        for (Assignment a : vacancies) {
            ids.addAll(jdbc.queryForList("SELECT id FROM vacancy_pay_change WHERE vacancy_id = ?", UUID.class,
                    a.vacancyId()));
            ids.addAll(jdbc.queryForList("SELECT vacancy_pay_change_id FROM vacancy_pay_change_worker "
                    + "WHERE vacancy_id = ?", UUID.class, a.vacancyId()));
            ids.addAll(jdbc.queryForList("SELECT vacancy_pay_change_id FROM vacancy_pay_structure "
                    + "WHERE vacancy_id = ? AND vacancy_pay_change_id IS NOT NULL", UUID.class, a.vacancyId()));
        }
        if (targetVersionId != null) {
            ids.addAll(jdbc.queryForList("SELECT id FROM vacancy_pay_change WHERE pay_structure_version_id = ?",
                    UUID.class, targetVersionId));
            ids.addAll(jdbc.queryForList("SELECT vacancy_pay_change_id FROM vacancy_pay_structure "
                    + "WHERE pay_structure_version_id = ? AND vacancy_pay_change_id IS NOT NULL", UUID.class,
                    targetVersionId));
        }
        return ids;
    }

    /** Each email told about a tracked change, with the titles of the notices it was told under. */
    private Map<String, Set<String>> toldEmails() {
        Map<String, Set<String>> titlesByEmail = new LinkedHashMap<>();
        for (UUID changeId : changeIds) {
            for (Map<String, Object> row : jdbc.queryForList("SELECT r.email, n.title "
                    + "FROM payroll_change_notice_recipient r JOIN payroll_change_notice n ON n.id = r.notice_id "
                    + "WHERE n.source_id = ?", changeId)) {
                titlesByEmail.computeIfAbsent((String) row.get("email"), e -> new LinkedHashSet<>())
                        .add((String) row.get("title"));
            }
        }
        return titlesByEmail;
    }

    private long revision() {
        return structures.findById(dailyStructureId).orElseThrow().revision();
    }

    /** A JWT for the Super Admin in this thread's SecurityContext while {@code action} runs. */
    private void asSuperAdmin(Runnable action) {
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(superAdminId.toString())
                .claim("super_admin", true)
                .claim("authorities", List.of(SUPER_ADMIN))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(jwtAuthenticationConverter.convert(jwt));
        try {
            action.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Optional<PayrollChangeNotice> notice(UUID changeId, ChangeNoticeKind kind) {
        return notices.findBySourceKindAndSourceIdAndNoticeKind(ChangeSourceKind.VACANCY_PAY_CHANGE, changeId, kind);
    }

    /** The notice's recipient rows by company: one row per company. */
    private Map<UUID, PayrollChangeNoticeRecipient> told(PayrollChangeNotice notice) {
        List<PayrollChangeNoticeRecipient> rows = recipients.findByNoticeIdOrderByCompanyNameAscCompanyIdAsc(
                notice.getId());
        assertThat(rows).extracting(PayrollChangeNoticeRecipient::getCompanyId).as("one recipient row per company")
                .doesNotHaveDuplicates();
        Map<UUID, PayrollChangeNoticeRecipient> byCompany = new LinkedHashMap<>();
        rows.forEach(r -> byCompany.put(r.getCompanyId(), r));
        return byCompany;
    }

    private void assertTold(Map<UUID, PayrollChangeNoticeRecipient> told, Company company, int vacancyCount) {
        PayrollChangeNoticeRecipient recipient = told.get(company.id());
        assertThat(recipient).as("a recipient row for company %s", company.id()).isNotNull();
        assertThat(recipient.getEmail()).isEqualTo(email(company));
        assertThat(recipient.getCompanyName()).isEqualTo(owners.get(company.id()).companyName());
        assertThat(recipient.getVacancyCount()).as("the company's changed vacancies").isEqualTo(vacancyCount);
        assertThat(recipient.getQueuedAt()).isNotNull();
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
     * Waits until the listener {@code listenerId} attempted the one publication about {@code changeId}, and returns
     * its status: COMPLETED, or FAILED when the call threw.
     */
    private String awaitListener(String listenerId, UUID changeId) {
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> count("SELECT count(*) "
                + "FROM event_publication WHERE listener_id = ? AND serialized_event LIKE ? AND " + ON_THEIR_WAY,
                listenerId, "%" + changeId + "%") == 0);
        List<String> statuses = jdbc.queryForList("SELECT status FROM event_publication WHERE listener_id = ? "
                + "AND serialized_event LIKE ?", String.class, listenerId, "%" + changeId + "%");
        assertThat(statuses).as("the one %s publication about %s", listenerId, changeId).hasSize(1);
        return statuses.get(0);
    }

    private String email(Company company) {
        return owners.get(company.id()).ownerEmail();
    }

    private List<String> ownerEmails() {
        return owners.values().stream().map(CompanyNoticeContact::ownerEmail).toList();
    }

    private int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
