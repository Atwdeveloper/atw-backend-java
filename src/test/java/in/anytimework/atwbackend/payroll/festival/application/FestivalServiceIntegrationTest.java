package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanyNoticeContact;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup.FestivalDay;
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
import in.anytimework.atwbackend.payroll.festival.domain.FestivalChangeAction;
import in.anytimework.atwbackend.payroll.festival.domain.FestivalScope;
import in.anytimework.atwbackend.payroll.festival.domain.FestivalStatus;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * The company festival calendar's admin side on the real database (payroll redesign step 2f, plan §18 AY):
 * {@link FestivalService} and {@link FestivalLookupImpl}.
 *
 * <ul>
 *   <li>Adding a festival for the whole company covers the company's running vacancies (never another company's),
 *       lists them with their Festival Pay limits, records who added it, and the lookup answers it for each of them.
 *       Once the save commits, the company owner is emailed (and only that company), and attendance rechecks the
 *       Earned Leave on the date.</li>
 *   <li>Refused: a date that has started (today), a multiplier outside a covered vacancy's limits (named, never
 *       clamped), and a second festival covering the same vacancy on the date.</li>
 *   <li>Sending a festival back unchanged saves nothing; a change saves one history row and tells the owner again; a
 *       delete is final and is told too.</li>
 * </ul>
 *
 * <p><b>How.</b> {@link CreditTestFixture} creates, once for the class, two companies with active owners: two Daily
 * vacancies of the first, one of the second, each with one worker, running from today far into the future. The
 * festivals are dated weeks ahead. The change-notice switch is on, with the same property as the other change-notice
 * tests so they share one Spring context. The tests commit; each deletes its festivals, their history, notices, outbox
 * rows and logs afterwards, and the class deletes the fixture's data at the end.</p>
 */
@SpringBootTest(properties = "atw.payroll.change-notices.enabled=true")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FestivalServiceIntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final String ON_THEIR_WAY = "status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')";
    private static final String EMAIL_EVENT = "in.anytimework.atwbackend.notification.application.EmailRequestedEvent";
    private static final String TEMPLATE_CODE = "PAYROLL_CHANGE_NOTICE";
    private static final String NOTICE_LISTENER = "payroll.change-notice.saved";
    private static final String CALENDAR_LISTENER = "attendance.festival-calendar-changed";
    private static final BigDecimal PAY_RATE = new BigDecimal("500.00");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private FestivalService festivals;
    @Autowired
    private FestivalLookup lookup;
    @Autowired
    private CompanyLookupService companies;
    @Autowired
    private PayrollChangeNoticeRepository notices;
    @Autowired
    private PayrollChangeNoticeRecipientRepository recipients;

    private CreditTestFixture fx;
    private LocalDate today;
    private LocalDate festivalDate;
    private Company first;
    private Company second;
    private final List<Assignment> firstsVacancies = new ArrayList<>();
    private Assignment secondsVacancy;
    private Map<UUID, CompanyNoticeContact> owners;
    private UUID adminId;

    @BeforeAll
    void createData() {
        today = LocalDate.now(clock);
        festivalDate = today.plusDays(40);
        String unique = unique();
        adminId = adminUsers.save(new AdminUser("festival-it-" + unique, "festival-it-" + unique + "@example.com",
                passwordEncoder.encode("Whatever@123"), "Festival IT", null, true, false)).getId();
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        first = fx.company();
        second = fx.newCompany();
        LocalDate farEnd = today.plusDays(10_000);
        firstsVacancies.add(dailyVacancy(first, farEnd));
        firstsVacancies.add(dailyVacancy(first, farEnd));
        secondsVacancy = dailyVacancy(second, farEnd);
        owners = companies.noticeContacts(List.of(first.id(), second.id()));
        assertThat(owners).as("each company has an active owner to email").hasSize(2);
    }

    @AfterEach
    void deleteTheTestsFestivals() {
        try {
            for (UUID changeId : changeIds()) {
                awaitAttempted(NOTICE_LISTENER, changeId);
                awaitAttempted(CALENDAR_LISTENER, changeId);
            }
            for (CompanyNoticeContact owner : owners.values()) {
                await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> count("SELECT count(*) "
                        + "FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? AND "
                        + ON_THEIR_WAY, EMAIL_EVENT, "%\"" + owner.ownerEmail() + "\"%") == 0);
            }
        } finally {
            deleteFestivals();
        }
    }

    @AfterAll
    void deleteData() {
        try {
            deleteFestivals();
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
                if (adminId != null) {
                    jdbc.update("DELETE FROM admin_user WHERE id = ?", adminId);
                }
            }
        }
    }

    // ============================================================================================== add

    @Test
    void add_coversTheCompanysRunningVacancies_andTellsItsOwnerOnly() {
        FestivalSaveResult saved = festivals.create(all(first, festivalDate, "Diwali IT", "2.5"), adminId);

        FestivalView festival = saved.festival();
        assertThat(saved.changed()).isTrue();
        assertThat(saved.warnings()).isEmpty();
        assertThat(festival.status()).isEqualTo(FestivalStatus.ACTIVE);
        assertThat(festival.editable()).isTrue();
        assertThat(festival.multiplier()).isEqualByComparingTo("2.5");
        assertThat(festival.createdBy().id()).isEqualTo(adminId);
        assertThat(saved.coveredVacancies()).extracting(CoveredVacancy::vacancyId)
                .containsExactlyInAnyOrder(firstsVacancies.get(0).vacancyId(), firstsVacancies.get(1).vacancyId());
        assertThat(saved.coveredVacancies()).allSatisfy(v -> {
            assertThat(v.festivalPayActive()).isTrue();
            assertThat(v.lowerLimit()).isEqualByComparingTo("1");
            assertThat(v.upperLimit()).isEqualByComparingTo("3");
            assertThat(v.activeWorkers()).isOne();
        });

        Assignment vacancy = firstsVacancies.get(0);
        Map<LocalDate, FestivalDay> days = lookup.festivals(first.id(), vacancy.vacancyId(), first.addressId(),
                today, festivalDate.plusDays(5));
        assertThat(days).containsOnlyKeys(festivalDate);
        assertThat(days.get(festivalDate).festivalId()).isEqualTo(festival.id());
        assertThat(days.get(festivalDate).multiplier()).isEqualByComparingTo("2.5");
        assertThat(lookup.festivals(second.id(), secondsVacancy.vacancyId(), second.addressId(), festivalDate,
                festivalDate)).as("another company's vacancy").isEmpty();

        FestivalDetailView detail = festivals.get(festival.id());
        assertThat(detail.history()).singleElement().satisfies(row -> {
            assertThat(row.action()).isEqualTo(FestivalChangeAction.ADDED);
            assertThat(row.title()).isEqualTo("Festival added: Diwali IT");
            assertThat(row.changedBy().id()).isEqualTo(adminId);
        });

        UUID changeId = detail.history().get(0).id();
        assertThat(awaitAttempted(NOTICE_LISTENER, changeId)).isEqualTo("COMPLETED");
        assertThat(awaitAttempted(CALENDAR_LISTENER, changeId)).isEqualTo("COMPLETED");
        PayrollChangeNotice notice = notices.findBySourceKindAndSourceIdAndNoticeKind(ChangeSourceKind.FESTIVAL,
                changeId, ChangeNoticeKind.CHANGE).orElseThrow();
        assertThat(notice.getStatus()).isEqualTo(ChangeNoticeStatus.DONE);
        assertThat(notice.getEffectiveFrom()).isEqualTo(festivalDate);
        assertThat(recipients.findByNoticeIdOrderByCompanyNameAscCompanyIdAsc(notice.getId()))
                .extracting(PayrollChangeNoticeRecipient::getCompanyId).containsExactly(first.id());
        assertThat(emailsTo(email(first), "Diwali IT")).isOne();
        assertThat(emailsTo(email(second), "Diwali IT")).isZero();
    }

    @Test
    void add_refusesADateThatHasStarted_andAMultiplierOutsideACoveredVacancysLimits() {
        assertThat(refused(() -> festivals.create(all(first, today, "Today IT", "2"), adminId)))
                .extracting(ApiError.FieldError::field).containsExactly("date");

        List<ApiError.FieldError> outside = refused(() -> festivals.create(all(first, festivalDate, "Too much IT",
                "3.5"), adminId));
        assertThat(outside).singleElement().satisfies(problem -> {
            assertThat(problem.field()).isEqualTo("multiplier");
            assertThat(problem.message()).startsWith("3.5× is outside the Festival Pay limits of ")
                    .contains("(1× to 3×)");
        });
        assertThat(count("SELECT count(*) FROM payroll_festival WHERE company_id = ?", first.id())).isZero();
    }

    @Test
    void add_refusesASecondFestivalForTheSameVacancyOnTheDate_butAnotherVacancyIsFine() {
        Assignment one = firstsVacancies.get(0);
        Assignment other = firstsVacancies.get(1);
        festivals.create(vacancies(first, festivalDate, "Holi IT", "2", one.vacancyId()), adminId);

        assertThat(refused(() -> festivals.create(all(first, festivalDate, "Holi too IT", "2"), adminId)))
                .singleElement().satisfies(problem -> {
                    assertThat(problem.field()).isEqualTo("scope");
                    assertThat(problem.message()).contains("“Holi IT” is already a festival on");
                });
        FestivalSaveResult second = festivals.create(vacancies(first, festivalDate, "Holi other IT", "1.5",
                other.vacancyId()), adminId);
        assertThat(second.coveredVacancies()).extracting(CoveredVacancy::vacancyId).containsExactly(other.vacancyId());
    }

    // ============================================================================================ change

    @Test
    void update_unchangedSavesNothing_aChangeSavesOneHistoryRow_andADeleteIsFinal() {
        FestivalView festival = festivals.create(all(first, festivalDate, "Pongal IT", "2"), adminId).festival();

        FestivalSaveResult same = festivals.update(festival.id(), all(null, festivalDate, " Pongal  IT ", "2.0000"),
                adminId);
        assertThat(same.changed()).isFalse();
        assertThat(festivals.get(festival.id()).history()).hasSize(1);

        FestivalSaveResult changed = festivals.update(festival.id(), all(null, festivalDate.plusDays(1), "Pongal IT",
                "2.25"), adminId);
        assertThat(changed.changed()).isTrue();
        assertThat(changed.festival().date()).isEqualTo(festivalDate.plusDays(1));
        assertThat(lookup.festivals(first.id(), firstsVacancies.get(0).vacancyId(), first.addressId(), festivalDate,
                festivalDate.plusDays(1))).containsOnlyKeys(festivalDate.plusDays(1));

        FestivalView deleted = festivals.delete(festival.id(), adminId);
        assertThat(deleted.status()).isEqualTo(FestivalStatus.DELETED);
        assertThat(deleted.deletedBy().id()).isEqualTo(adminId);
        assertThat(lookup.festivals(first.id(), firstsVacancies.get(0).vacancyId(), first.addressId(), festivalDate,
                festivalDate.plusDays(1))).isEmpty();
        assertThat(festivals.get(festival.id()).history()).extracting(FestivalHistoryRow::action)
                .containsExactlyInAnyOrder(FestivalChangeAction.ADDED, FestivalChangeAction.CHANGED,
                        FestivalChangeAction.DELETED);
        assertThatThrownBy(() -> festivals.delete(festival.id(), adminId)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("This festival was deleted, so it can't be deleted.");

        for (UUID changeId : changeIds()) {
            assertThat(awaitAttempted(NOTICE_LISTENER, changeId)).isEqualTo("COMPLETED");
        }
        assertThat(emailsTo(email(first), "Pongal IT")).as("added, changed and deleted").isEqualTo(3);
    }

    // =========================================================================================== fixtures

    private Assignment dailyVacancy(Company company, LocalDate end) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, PAY_RATE, today, end, false, null, null, false);
    }

    private static FestivalCommand all(Company company, LocalDate date, String name, String multiplier) {
        return new FestivalCommand(company == null ? null : company.id(), date, name, new BigDecimal(multiplier),
                FestivalScope.ALL, List.of(), List.of());
    }

    private static FestivalCommand vacancies(Company company, LocalDate date, String name, String multiplier,
                                             UUID... vacancyIds) {
        return new FestivalCommand(company.id(), date, name, new BigDecimal(multiplier), FestivalScope.VACANCY,
                List.of(), List.of(vacancyIds));
    }

    private static List<ApiError.FieldError> refused(Runnable call) {
        BusinessRuleException e = (BusinessRuleException) org.assertj.core.api.Assertions.catchThrowable(call::run);
        assertThat(e).as("refused").isNotNull();
        return e.getFieldErrors();
    }

    /** Every history row of the class's companies' festivals. */
    private List<UUID> changeIds() {
        return jdbc.queryForList("SELECT c.id FROM payroll_festival_change c JOIN payroll_festival f "
                + "ON f.id = c.festival_id WHERE f.company_id IN (?, ?)", UUID.class, first.id(), second.id());
    }

    private void deleteFestivals() {
        if (first == null) {
            return;
        }
        List<UUID> changes = changeIds();
        try {
            for (CompanyNoticeContact owner : owners.values()) {
                jdbc.update("DELETE FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? "
                        + "AND serialized_event LIKE ?", EMAIL_EVENT, "%" + TEMPLATE_CODE + "%",
                        "%\"" + owner.ownerEmail() + "\"%");
                jdbc.update("DELETE FROM notification_log WHERE recipient = ? AND template_code = ?",
                        owner.ownerEmail(), TEMPLATE_CODE);
            }
        } finally {
            for (UUID changeId : changes) {
                jdbc.update("DELETE FROM payroll_change_notice_recipient WHERE notice_id IN "
                        + "(SELECT id FROM payroll_change_notice WHERE source_id = ?)", changeId);
                jdbc.update("DELETE FROM payroll_change_notice WHERE source_id = ?", changeId);
                jdbc.update("DELETE FROM event_publication WHERE listener_id IN (?, ?) AND serialized_event LIKE ?",
                        NOTICE_LISTENER, CALENDAR_LISTENER, "%" + changeId + "%");
            }
            Set<UUID> companyIds = new LinkedHashSet<>(List.of(first.id(), second.id()));
            for (UUID companyId : companyIds) {
                jdbc.update("DELETE FROM payroll_festival_change WHERE festival_id IN "
                        + "(SELECT id FROM payroll_festival WHERE company_id = ?)", companyId);
                jdbc.update("DELETE FROM payroll_festival WHERE company_id = ?", companyId);
            }
        }
    }

    /** Waits until the listener attempted its one publication about {@code changeId}; returns its status. */
    private String awaitAttempted(String listenerId, UUID changeId) {
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> count("SELECT count(*) "
                + "FROM event_publication WHERE listener_id = ? AND serialized_event LIKE ? AND " + ON_THEIR_WAY,
                listenerId, "%" + changeId + "%") == 0);
        List<String> statuses = jdbc.queryForList("SELECT status FROM event_publication WHERE listener_id = ? "
                + "AND serialized_event LIKE ?", String.class, listenerId, "%" + changeId + "%");
        assertThat(statuses).as("the one %s publication about %s", listenerId, changeId).hasSize(1);
        return statuses.get(0);
    }

    /** The change-notice emails queued in the outbox to {@code email} whose variables contain {@code text}. */
    private int emailsTo(String email, String text) {
        return count("SELECT count(*) FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? "
                + "AND serialized_event LIKE ? AND serialized_event LIKE ?", EMAIL_EVENT, "%" + TEMPLATE_CODE + "%",
                "%\"" + email + "\"%", "%" + text + "%");
    }

    private String email(Company company) {
        return owners.get(company.id()).ownerEmail();
    }

    private int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
