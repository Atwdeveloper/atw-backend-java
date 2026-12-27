package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeSavedEvent;
import in.anytimework.atwbackend.payroll.changenotice.application.PayrollChangeWithdrawnEvent;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeWorker;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeWorkerRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValue;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValueRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind.VACANCY_PAY_CHANGE;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LUNCH_MINUTES;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayChangeSkipReason.ALREADY_ON_VERSION;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayChangeSkipReason.BLOCKED;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayChangeSkipReason.CHANGE_ALREADY_SCHEDULED;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayChangeSkipReason.CHANGED_WHILE_SAVING;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayChangeSkipReason.DATE_NOT_AFTER_CURRENT;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayChangeVacancyRow.Outcome.CHANGE;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayChangeVacancyRow.Outcome.SKIP;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.component;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.DAILY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind.LOCK_BREAK;
import static in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind.MOVE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind.PUBLISH;
import static in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope.TYPE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope.VACANCY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeStatus.CANCELLED;
import static in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeStatus.SAVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link VacancyPayChangeService} on the real database (payroll redesign step 2e, plan §18 AW-1 to AW-4): a Super
 * Admin moves one running vacancy, or every running vacancy of a type, to a newer Pay Structure version, or breaks one
 * vacancy's lock, from a date; each with a preview; and cancels a saved change before its date.
 *
 * <ul>
 *   <li>A save adds one pay terms period per changed vacancy from the date (earlier days keep the old period). The
 *       period holds exactly the values its new quote used, and the change row keeps the counts, the details and the
 *       workers to tell. The change notice event is published with it (AW-3).</li>
 *   <li>A move keeps the company's real choices and gives a value left at the old default the new default (AW-1). A
 *       lock break changes only the values asked for, on the vacancy's own version.</li>
 *   <li>A preview saves nothing and shows what the save then does. Every refusal names the field to fix.</li>
 *   <li>The minimum wage refuses only a failure the change causes, and the gross pay cap follows its setting
 *       (AW-2).</li>
 *   <li>A cancel deletes the change's periods and keeps the change as CANCELLED (AW-4). Saves and cancels take turns:
 *       two saves of one move at once leave one period.</li>
 * </ul>
 *
 * <p><b>Daily version 2.</b> A move needs a newer ACTIVE version, and activating one changes the global Daily
 * structure. So the class activates version 2 once (Bonus 15% instead of 8.33%, Overtime Pay default 1.5× instead of
 * 2×), dated 300 days ahead: after every Daily vacancy already in atw_test has ended, so a TYPE move reaches only this
 * class's vacancies, which run for 400 days. Every move date is on or after that start. At the end the class deletes
 * every Pay Structure row it added, puts the structure rows back exactly as they were (as
 * {@code PayStructureConcurrencyIntegrationTest} does) and checks they are.</p>
 *
 * <p><b>How.</b> The vacancies come from {@link CreditTestFixture}: created, published on version 1 and filled through
 * the real services, with the fixture's own designation and minimum wage (300 a day). The tests commit (the race needs
 * real commits). After each test the class deletes the 2e rows it made, in foreign-key order (the workers to tell, the
 * periods' values, the periods, the change rows), before the fixture deletes the rest. A switch every vacancy would see
 * (a designation's gross pay cap, a setting, a minimum wage, a draft version) is made in a transaction that is always
 * rolled back, so no other test sees it. Change notices are off in the test profile, so nothing is sent: the notice
 * events are checked with {@link RecordApplicationEvents}, which records what the test's own thread publishes.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@RecordApplicationEvents
class VacancyPayChangeServiceIntegrationTest {

    /** The Pay Structure child tables, children first: the order the rows the class added are deleted in. */
    private static final List<String> PAY_STRUCTURE_CHILD_TABLES = List.of(
            "pay_component_base_item",
            "pay_structure_component_statutory",
            "pay_structure_statutory_category",
            "pay_structure_component",
            "pay_structure_version",
            "pay_component");

    /** Daily version 1's Bonus and Overtime Pay default as seeded (checked before version 2 is made). */
    private static final String V1_BONUS = "8.33";
    private static final String V1_OVERTIME = "2";
    /** Version 2: Bonus 15%, fixed; Overtime Pay default 1.5×, its limits and hours unchanged. */
    private static final String V2_BONUS = "15";
    private static final String V2_OVERTIME = "1.5";
    /** Overtime Pay's seeded "starts after" hours: default 1, the company may pick 0 to 4. */
    private static final int OVERTIME_DEFAULT_HOURS = 1;

    /**
     * A Daily rate well above the lowest lawful one under both versions at the fixture's 300 a day (Basic at the 300
     * floor plus its Included Benefits: 340 under version 1, about 360 under version 2).
     */
    private static final BigDecimal DAILY_RATE = new BigDecimal("500.00");
    /** A Daily rate below the lowest lawful one under both versions, to read each version's lowest lawful rate. */
    private static final BigDecimal UNLAWFUL_RATE = new BigDecimal("300.00");
    /** A minimum daily wage the 500 a day rate can't carry under either version. */
    private static final BigDecimal HIGH_WAGE = new BigDecimal("1000.00");

    private static final String REASON = "The company agreed the new Bonus";
    private static final String ACTOR_NAME = "Pay Change Actor";
    /** {@code ChangeImpactService.PAY_CHANGE_SCOPE} (package-private there). */
    private static final String PAY_CHANGE_SCOPE =
            "The running vacancies whose pay terms this change moves or whose lock it breaks";
    private static final String TIMES_UNIT = "(×)";
    private static final String PERCENT_UNIT = "(%)";

    /** Compares values by amount (a stored 2.0000 equals a sent 2), every other field as it is. */
    private static final RecursiveComparisonConfiguration BY_AMOUNT = RecursiveComparisonConfiguration.builder()
            .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
            .build();

    @Autowired
    private ApplicationContext context;
    @Autowired
    private VacancyPayChangeService service;
    @Autowired
    private VacancyPayChangeQueryService queries;
    @Autowired
    private VacancyPayChangePlanner planner;
    @Autowired
    private VacancyPayChangeWriter writer;
    @Autowired
    private VacancyPayTermsServiceImpl payTerms;
    @Autowired
    private VacancyPayStructureRepository periods;
    @Autowired
    private VacancyPayComponentValueRepository periodValues;
    @Autowired
    private VacancyPayChangeWorkerRepository changeWorkers;
    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private CompanyLookupService companies;
    @Autowired
    private DesignationLookupService designations;
    @Autowired
    private MinimumWageRateRepository minimumWageRates;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private Clock clock;
    @Autowired
    private ApplicationEvents events;

    private CreditTestFixture fx;
    private TransactionTemplate tx;
    private PayStructureSnapshot payStructureSeeds;
    private UUID superAdmin;
    private PayStructureTestClient client;

    private UUID dailyStructureId;
    private UUID v1Id;
    private int v1No;
    private UUID v2Id;
    private int v2No;
    /** Version 2's first day: 300 days ahead. */
    private LocalDate v2From;
    /** The last day of this class's vacancies: 400 days ahead, after every move date. */
    private LocalDate vacancyEnd;
    private UUID bonusId;
    private String bonusName;
    private UUID overtimeId;
    private String overtimeName;
    private UUID festivalId;

    /** The vacancies the current test made, and the changes it saved; {@link #deleteTheTestsOwnRows} deletes them. */
    private final Set<UUID> myVacancyIds = new LinkedHashSet<>();
    private final Set<UUID> changeIds = new LinkedHashSet<>();

    /** Every column of the structure rows (by id) and the ids of every child-table row (by table). */
    private record PayStructureSnapshot(Map<UUID, Map<String, Object>> structureRows,
                                        Map<String, Set<UUID>> childIds) {
    }

    // ================================================================================================== set-up

    /**
     * The fixture's master data, a committed Super Admin (activation stores who activated, and every change stores who
     * saved it) and Daily version 2. Checks first that Daily has no draft and no upcoming version, and that version 1
     * still has the seeded values the expected texts below are written for.
     */
    @BeforeAll
    void createTheMasterDataAndDailyVersion2() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        tx = new TransactionTemplate(transactionManager);
        payStructureSeeds = payStructureSnapshot();
        superAdmin = PayStructureTestClient.saveSuperAdmin(adminUsers, passwordEncoder, "vacancy-pay-change",
                ACTOR_NAME);
        client = new PayStructureTestClient(controller, structures, jwtAuthenticationConverter, superAdmin);

        PayStructureSummaryResponse daily = client.structure(DAILY);
        assertThat(daily.draft()).as("no Daily draft is left in atw_test").isNull();
        assertThat(daily.upcoming()).as("no upcoming Daily version is left in atw_test").isEmpty();
        dailyStructureId = daily.id();
        v1Id = daily.inForce().versionId();
        v1No = daily.inForce().versionNo();
        v2From = today().plusDays(300);
        vacancyEnd = today().plusDays(400);

        PayStructureVersionResponse draft = client.start(dailyStructureId).draft();
        PayStructureVersionResponse.Component bonus = component(draft, ComponentKind.STATUTORY_BONUS);
        PayStructureVersionResponse.Component overtime = component(draft, ComponentKind.OVERTIME_PAY);
        bonusId = bonus.componentId();
        bonusName = bonus.name();
        overtimeId = overtime.componentId();
        overtimeName = overtime.name();
        festivalId = component(draft, ComponentKind.FESTIVAL_PAY).componentId();
        assertThat(bonus.value()).as("Daily version %s's Bonus, as seeded", v1No).isEqualByComparingTo(V1_BONUS);
        assertThat(bonus.companyMin()).isEqualByComparingTo(V1_BONUS);
        assertThat(bonus.companyMax()).isEqualByComparingTo(V1_BONUS);
        assertThat(overtime.value()).as("Overtime Pay's default, as seeded").isEqualByComparingTo(V1_OVERTIME);
        assertThat(overtime.companyMin()).isEqualByComparingTo("1");
        assertThat(overtime.companyMax()).isEqualByComparingTo("3");
        assertThat(overtime.startsAfterHours()).isEqualTo(new PayStructureVersionResponse.StartsAfterHours(
                OVERTIME_DEFAULT_HOURS, 0, 4));

        client.update(dailyStructureId, bonusId,
                PayStructureTestClient.Form.from(bonus).value(V2_BONUS).limits(V2_BONUS, V2_BONUS));
        client.update(dailyStructureId, overtimeId, PayStructureTestClient.Form.from(overtime).value(V2_OVERTIME));
        PayStructureVersionResponse activated = client.activate(dailyStructureId, v2From,
                "Step 2e test: Bonus 15%, Overtime Pay default 1.5x").draft();
        assertThat(activated.state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(activated.effectiveFrom()).isEqualTo(v2From);
        v2Id = activated.versionId();
        v2No = activated.versionNo();
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            deletePayTermsChanges();
        } finally {
            try {
                fx.cleanUp();
            } finally {
                changeIds.clear();
                myVacancyIds.clear();
            }
        }
    }

    /**
     * Puts Daily back: deletes every Pay Structure row the class added (version 2, and a draft if a failed set-up left
     * one), children first, and restores the structure rows' columns exactly; then deletes the Super Admin and the
     * fixture's master data, and checks the Pay Structures are as they were.
     */
    @AfterAll
    void restoreDailyAndDeleteTheMasterData() {
        try {
            if (payStructureSeeds != null) {
                restorePayStructures(payStructureSeeds);
            }
        } finally {
            try {
                if (superAdmin != null) {
                    jdbc.update("DELETE FROM admin_user WHERE id = ?", superAdmin);
                }
            } finally {
                if (fx != null) {
                    fx.deleteMasterData();
                }
            }
        }
        if (payStructureSeeds != null) {
            assertThat(payStructureSnapshot()).as("the Pay Structures are back as they were")
                    .isEqualTo(payStructureSeeds);
        }
    }

    // ================================================================================================== move

    /**
     * One vacancy moved to version 2. The preview shows exactly what the save then does. The save adds one MOVE period
     * from the date on version 2 that names the change, with the cleaned reason and the admin, and holds every value
     * the new terms' quote used (the snapshot is that quote). The change row has the counts and the details, the
     * vacancy's one worker is recorded to tell, and the change notice event is published.
     */
    @Test
    void aVacancyMove_addsOnePeriodFromTheDate_withTheValuesItsQuoteUsed_andRecordsWhoToTell() {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        MovePayTermsCommand command = new MovePayTermsCommand(VACANCY, a.vacancyId(), v2Id, from,
                "  The company \t agreed   the new Bonus ");

        PayChangePreviewView preview = service.previewMove(command);
        PayChangeResultView result = saveMove(command);

        assertThat(preview.kind()).isEqualTo(MOVE);
        assertThat(preview.scope()).isEqualTo(VACANCY);
        assertThat(preview.effectiveFrom()).isEqualTo(from);
        assertThat(preview.target()).isEqualTo(new PayChangePreviewView.Target(v2Id, DAILY, v2No, v2From));
        assertThat(preview.toChange()).isEqualTo(1);
        assertThat(preview.skipped()).isZero();
        assertThat(preview.workersToNotify()).isEqualTo(1);
        assertThat(preview.skippedByReason()).isEmpty();
        assertThat(preview.vacanciesCut()).isFalse();
        assertThat(preview.notes()).startsWith(VacancyPayChangeService.PREVIEW_RECHECK,
                VacancyPayChangeService.PREVIEW_WORKERS);
        assertThat(preview.impact().countedOn()).isEqualTo(from);
        assertThat(preview.impact().scope()).isEqualTo(PAY_CHANGE_SCOPE);
        assertThat(preview.impact().vacancies()).isEqualTo(1);
        assertThat(preview.impact().workers()).isEqualTo(1);
        assertThat(preview.impact().companies()).isEqualTo(1);
        assertThat(preview.money().vacanciesQuoted()).isEqualTo(1);
        assertThat(preview.money().vacanciesNotQuoted()).isZero();
        assertThat(preview.money().companyBillChangePerDay()).isNotNull();
        assertThat(preview.money().workerWagesChangePerDay()).isNotNull();

        assertThat(result.kind()).isEqualTo(MOVE);
        assertThat(result.scope()).isEqualTo(VACANCY);
        assertThat(result.effectiveFrom()).isEqualTo(from);
        assertThat(result.changed()).isEqualTo(1);
        assertThat(result.skipped()).isZero();
        assertThat(result.skippedByReason()).isEmpty();
        assertThat(result.vacanciesCut()).isFalse();
        assertThat(result.companiesToNotify()).isEqualTo(1);
        assertThat(result.workersToNotify()).isEqualTo(1);
        assertThat(result.notes()).as("the test profile switches change notices off").containsExactly(
                "Company owners aren't emailed: change notices are switched off.",
                "Workers aren't messaged yet: 1 worker is recorded to tell.");
        assertThat(result.vacancies()).as("what the preview showed").isEqualTo(preview.vacancies());
        PayChangeVacancyRow row = only(result.vacancies());
        assertThat(row.vacancyId()).isEqualTo(a.vacancyId());
        assertThat(row.vacancyCode()).isEqualTo(codeOf(a));
        assertThat(row.companyId()).isEqualTo(a.companyId());
        assertThat(row.companyName()).startsWith("Credit IT Co");
        assertThat(row.workers()).isEqualTo(1);
        assertThat(row.fromVersionNo()).isEqualTo(v1No);
        assertThat(row.toVersionNo()).isEqualTo(v2No);
        assertThat(row.outcome()).isEqualTo(CHANGE);
        assertThat(row.skipReason()).isNull();
        assertThat(row.skipText()).isNull();
        assertThat(row.blocks()).isEmpty();
        assertThat(row.valueChanges()).usingRecursiveFieldByFieldElementComparator(BY_AMOUNT)
                .containsExactlyInAnyOrder(bonusRaised(), overtimeDefaultLowered());
        assertThat(row.warnings()).contains(overtimeLoweredWarning());

        List<VacancyPayStructure> terms = periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId());
        assertThat(terms).extracting(VacancyPayStructure::getChangeKind, VacancyPayStructure::getEffectiveFrom,
                        VacancyPayStructure::getPayStructureVersionId, VacancyPayStructure::getVacancyPayChangeId)
                .containsExactly(tuple(PUBLISH, a.start(), v1Id, null), tuple(MOVE, from, v2Id, result.changeId()));
        VacancyPayStructure moved = terms.get(1);
        assertThat(moved.getReason()).isEqualTo(REASON);
        assertThat(moved.getChangedByAdminId()).isEqualTo(superAdmin);
        assertTheValuesAreTheQuotes(moved);
        Map<UUID, VacancyPayComponentValue> values = valuesOf(moved);
        assertThat(values.get(bonusId).getValue()).isEqualByComparingTo(V2_BONUS);
        assertThat(values.get(overtimeId).getValue()).isEqualByComparingTo(V2_OVERTIME);
        assertThat(values.get(overtimeId).getStartsAfterHours()).isEqualTo(OVERTIME_DEFAULT_HOURS);
        JsonNode quote = quoteOf(moved);
        assertThat(quote.path("payStructureVersionId").asString()).isEqualTo(v2Id.toString());
        assertThat(quote.path("versionNo").intValue()).isEqualTo(v2No);
        assertThat(objectMapper.treeToValue(quote.path("asOf"), LocalDate.class)).isEqualTo(from);
        assertThat(quote.path("payRate").decimalValue()).isEqualByComparingTo(DAILY_RATE);
        assertThat(quote.path("blocks").size()).isZero();
        assertThat(valueUsed(quote, overtimeId).path("chosen").booleanValue()).as("a default, not a choice").isFalse();

        PayChangeView view = queries.view(result.changeId());
        assertThat(view.id()).isEqualTo(result.changeId());
        assertThat(view.kind()).isEqualTo(MOVE);
        assertThat(view.scope()).isEqualTo(VACANCY);
        assertThat(view.vacancyType()).isEqualTo(DAILY);
        assertThat(view.vacancyId()).isEqualTo(a.vacancyId());
        assertThat(view.payStructureVersionId()).isEqualTo(v2Id);
        assertThat(view.versionNo()).isEqualTo(v2No);
        assertThat(view.effectiveFrom()).isEqualTo(from);
        assertThat(view.reason()).isEqualTo(REASON);
        assertThat(view.changedBy().id()).isEqualTo(superAdmin);
        assertThat(view.changedBy().name()).isEqualTo(ACTOR_NAME);
        assertThat(view.createdAt()).isNotNull();
        assertThat(view.vacanciesChanged()).isEqualTo(1);
        assertThat(view.vacanciesSkipped()).isZero();
        assertThat(view.workersToNotify()).isEqualTo(1);
        assertThat(view.status()).isEqualTo(SAVED);
        assertThat(view.cancelledAt()).isNull();
        assertThat(view.cancelledBy()).isNull();
        assertThat(view.cancelReason()).isNull();
        assertThat(view.details().skipped()).isEmpty();
        VacancyPayChangeDetails.Changed changed = only(view.details().changed());
        assertThat(changed.vacancyId()).isEqualTo(a.vacancyId());
        assertThat(changed.vacancyCode()).isEqualTo(row.vacancyCode());
        assertThat(changed.companyId()).isEqualTo(a.companyId());
        assertThat(changed.fromVersionId()).isEqualTo(v1Id);
        assertThat(changed.fromVersionNo()).isEqualTo(v1No);
        assertThat(changed.toVersionId()).isEqualTo(v2Id);
        assertThat(changed.toVersionNo()).isEqualTo(v2No);
        assertThat(changed.workers()).isEqualTo(1);
        assertThat(changed.valueChanges()).usingRecursiveFieldByFieldElementComparator(BY_AMOUNT)
                .containsExactlyElementsOf(row.valueChanges());
        assertThat(changed.warnings()).isEqualTo(row.warnings());

        assertThat(changeWorkers.findByVacancyPayChangeId(result.changeId()))
                .extracting(VacancyPayChangeWorker::getVacancyId, VacancyPayChangeWorker::getWorkerId)
                .containsExactly(tuple(a.vacancyId(), a.workerId()));
        assertThat(savedEvents()).containsExactly(new PayrollChangeSavedEvent(VACANCY_PAY_CHANGE, result.changeId()));
        assertThat(withdrawnEvents()).isEmpty();
    }

    /**
     * AW-1 "keep real choices": a vacancy whose company picked Overtime Pay 2.5× after 3 hours keeps both on version
     * 2 (still inside its limits), so only the fixed Bonus changes; a vacancy left at the old 2× default gets the new
     * 1.5× default, with a warning that it lowers its workers' pay. Both periods hold what each quote used.
     */
    @Test
    void aMove_keepsTheCompanysRealChoice_andGivesAValueLeftAtTheOldDefaultTheNewDefault() {
        Assignment chose = runningVacancy();
        chooseOvertime(chose, "2.5", 3);
        Assignment leftAlone = runningVacancy();
        LocalDate from = v2From.plusDays(5);

        PayChangeVacancyRow kept = only(saveMove(moveOne(chose, from)).vacancies());
        PayChangeVacancyRow replaced = only(saveMove(moveOne(leftAlone, from)).vacancies());

        assertThat(kept.valueChanges()).usingRecursiveFieldByFieldElementComparator(BY_AMOUNT)
                .containsExactly(bonusRaised());
        assertThat(kept.warnings()).noneMatch(w -> w.startsWith("This lowers") || w.startsWith("This may lower"));
        VacancyPayStructure keptPeriod = latestPeriod(chose);
        assertTheValuesAreTheQuotes(keptPeriod);
        assertThat(valuesOf(keptPeriod).get(overtimeId).getValue()).isEqualByComparingTo("2.5");
        assertThat(valuesOf(keptPeriod).get(overtimeId).getStartsAfterHours()).isEqualTo(3);
        assertThat(valueUsed(quoteOf(keptPeriod), overtimeId).path("chosen").booleanValue())
                .as("still the company's choice").isTrue();

        assertThat(replaced.valueChanges()).usingRecursiveFieldByFieldElementComparator(BY_AMOUNT)
                .containsExactlyInAnyOrder(bonusRaised(), overtimeDefaultLowered());
        assertThat(replaced.warnings()).contains(overtimeLoweredWarning());
        VacancyPayStructure replacedPeriod = latestPeriod(leftAlone);
        assertTheValuesAreTheQuotes(replacedPeriod);
        assertThat(valuesOf(replacedPeriod).get(overtimeId).getValue()).isEqualByComparingTo(V2_OVERTIME);
        assertThat(valuesOf(replacedPeriod).get(overtimeId).getStartsAfterHours()).isEqualTo(OVERTIME_DEFAULT_HOURS);
        assertThat(valueUsed(quoteOf(replacedPeriod), overtimeId).path("chosen").booleanValue()).isFalse();
    }

    /**
     * A TYPE move moves every Daily vacancy running on its date that can move, one whose worker has left too, and
     * lists the ones it skips with their reasons: a vacancy moved to version 2 earlier is already on it, and a vacancy
     * with a change saved from a later date keeps that change (append-only). The workers to tell are those of the
     * moved vacancies. Saved again, no vacancy can move, and the refusal counts them by reason.
     *
     * <p>A Daily vacancy another class left in atw_test (a run stopped before its {@code @AfterAll}) moves or is
     * skipped too, so the totals are checked against the rows listed: exact for this test's own rows, and equal to
     * this test's own counts whenever nothing else is listed.</p>
     */
    @Test
    void aTypeMove_movesEveryRunningVacancyThatCan_oneWithNoWorkerToo_andListsTheSkippedOnes() {
        LocalDate typeDate = v2From.plusDays(10);
        LocalDate laterDate = typeDate.plusDays(10);
        Assignment onV2 = runningVacancy();
        Assignment scheduled = runningVacancy();
        Assignment noWorker = runningVacancy();
        Assignment plain = runningVacancy();
        endAssignment(noWorker);
        saveMove(moveOne(onV2, v2From));
        saveMove(moveOne(scheduled, laterDate));
        Set<UUID> mine = Set.of(onV2.vacancyId(), scheduled.vacancyId(), noWorker.vacancyId(), plain.vacancyId());
        MovePayTermsCommand command = moveDaily(typeDate);

        PayChangePreviewView preview = service.previewMove(command);
        PayChangeResultView result = saveMove(command);

        String alreadyOn = "Already on " + DAILY.label() + " version " + v2No + ".";
        String alreadySaved = "A change from " + PayText.date(laterDate) + " is already saved: pick a later date, or"
                + " cancel that change first.";
        assertThat(result.vacanciesCut()).as("every row is listed, so the totals can be checked").isFalse();
        List<PayChangeVacancyRow> others = result.vacancies().stream().filter(r -> !mine.contains(r.vacancyId()))
                .toList();
        List<PayChangeVacancyRow> othersMoved = others.stream().filter(r -> r.outcome() == CHANGE).toList();
        int otherWorkers = othersMoved.stream().mapToInt(PayChangeVacancyRow::workers).sum();
        long companies = result.vacancies().stream().filter(r -> r.outcome() == CHANGE)
                .map(PayChangeVacancyRow::companyId).distinct().count();
        if (othersMoved.isEmpty()) {
            assertThat(companies).as("this test's moved vacancies share one company").isOne();
        }
        assertThat(preview.scope()).isEqualTo(TYPE);
        assertThat(preview.toChange()).isEqualTo(2 + othersMoved.size());
        assertThat(preview.skipped()).isEqualTo(2 + others.size() - othersMoved.size());
        assertThat(preview.workersToNotify()).isEqualTo(1 + otherWorkers);
        assertThat(preview.impact().vacancies()).isEqualTo(2 + othersMoved.size());
        assertThat(preview.impact().workers()).isEqualTo(1 + otherWorkers);
        assertThat(preview.impact().companies()).isEqualTo((int) companies);
        assertThat(preview.money().vacanciesQuoted()).as("a vacancy with no worker adds nothing, and counts")
                .isEqualTo(2 + othersMoved.size());

        assertThat(result.scope()).isEqualTo(TYPE);
        assertThat(result.changed()).isEqualTo(2 + othersMoved.size());
        assertThat(result.skipped()).isEqualTo(2 + others.size() - othersMoved.size());
        assertThat(result.skippedByReason()).as("the skipped rows counted by reason")
                .isEqualTo(skipCounts(result.vacancies()));
        assertThat(result.companiesToNotify()).isEqualTo((int) companies);
        assertThat(result.workersToNotify()).isEqualTo(1 + otherWorkers);
        if (others.isEmpty()) {
            assertThat(result.skippedByReason()).containsExactly(new SkipCount(ALREADY_ON_VERSION, 1),
                    new SkipCount(CHANGE_ALREADY_SCHEDULED, 1));
            assertThat(result.notes()).last().isEqualTo("Workers aren't messaged yet: 1 worker is recorded to tell.");
        }
        assertThat(result.vacancies()).as("the moved vacancies first").extracting(PayChangeVacancyRow::outcome)
                .isSorted();
        assertThat(result.vacancies().stream().filter(r -> mine.contains(r.vacancyId())))
                .extracting(PayChangeVacancyRow::outcome).containsExactly(CHANGE, CHANGE, SKIP, SKIP);
        assertThat(result.vacancies()).as("what the preview showed").isEqualTo(preview.vacancies());
        Map<UUID, PayChangeVacancyRow> rows = byVacancy(result.vacancies());
        PayChangeVacancyRow noWorkerRow = rows.get(noWorker.vacancyId());
        assertThat(noWorkerRow.outcome()).isEqualTo(CHANGE);
        assertThat(noWorkerRow.workers()).isZero();
        assertThat(noWorkerRow.fromVersionNo()).isEqualTo(v1No);
        assertThat(noWorkerRow.toVersionNo()).isEqualTo(v2No);
        PayChangeVacancyRow plainRow = rows.get(plain.vacancyId());
        assertThat(plainRow.outcome()).isEqualTo(CHANGE);
        assertThat(plainRow.workers()).isEqualTo(1);
        assertThat(plainRow.warnings()).contains(overtimeLoweredWarning());
        PayChangeVacancyRow onV2Row = rows.get(onV2.vacancyId());
        assertThat(onV2Row.outcome()).isEqualTo(SKIP);
        assertThat(onV2Row.skipReason()).isEqualTo(ALREADY_ON_VERSION);
        assertThat(onV2Row.skipText()).isEqualTo(alreadyOn);
        assertThat(onV2Row.fromVersionNo()).as("the version it is on").isEqualTo(v2No);
        PayChangeVacancyRow scheduledRow = rows.get(scheduled.vacancyId());
        assertThat(scheduledRow.outcome()).isEqualTo(SKIP);
        assertThat(scheduledRow.skipReason()).isEqualTo(CHANGE_ALREADY_SCHEDULED);
        assertThat(scheduledRow.skipText()).isEqualTo(alreadySaved);

        PayChangeView view = queries.view(result.changeId());
        assertThat(view.scope()).isEqualTo(TYPE);
        assertThat(view.vacancyType()).isEqualTo(DAILY);
        assertThat(view.vacancyId()).isNull();
        assertThat(view.payStructureVersionId()).isEqualTo(v2Id);
        assertThat(view.versionNo()).isEqualTo(v2No);
        assertThat(view.effectiveFrom()).isEqualTo(typeDate);
        assertThat(view.vacanciesChanged()).isEqualTo(2 + othersMoved.size());
        assertThat(view.vacanciesSkipped()).isEqualTo(2 + others.size() - othersMoved.size());
        assertThat(view.workersToNotify()).isEqualTo(1 + otherWorkers);
        assertThat(view.details().changed().stream().filter(c -> mine.contains(c.vacancyId())))
                .extracting(VacancyPayChangeDetails.Changed::vacancyId, VacancyPayChangeDetails.Changed::workers)
                .containsExactlyInAnyOrder(tuple(noWorker.vacancyId(), 0), tuple(plain.vacancyId(), 1));
        assertThat(view.details().skipped().stream().filter(c -> mine.contains(c.vacancyId())))
                .extracting(VacancyPayChangeDetails.Skipped::vacancyId, VacancyPayChangeDetails.Skipped::reason,
                        VacancyPayChangeDetails.Skipped::text)
                .containsExactlyInAnyOrder(tuple(onV2.vacancyId(), ALREADY_ON_VERSION, alreadyOn),
                        tuple(scheduled.vacancyId(), CHANGE_ALREADY_SCHEDULED, alreadySaved));

        for (Assignment movedNow : List.of(noWorker, plain)) {
            assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(movedNow.vacancyId()))
                    .extracting(VacancyPayStructure::getChangeKind, VacancyPayStructure::getEffectiveFrom,
                            VacancyPayStructure::getPayStructureVersionId, VacancyPayStructure::getVacancyPayChangeId)
                    .containsExactly(tuple(PUBLISH, movedNow.start(), v1Id, null),
                            tuple(MOVE, typeDate, v2Id, result.changeId()));
        }
        assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(onV2.vacancyId()))
                .extracting(VacancyPayStructure::getEffectiveFrom).containsExactly(onV2.start(), v2From);
        assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(scheduled.vacancyId()))
                .extracting(VacancyPayStructure::getEffectiveFrom).containsExactly(scheduled.start(), laterDate);
        assertThat(changeWorkers.findByVacancyPayChangeId(result.changeId()).stream()
                .filter(w -> mine.contains(w.getVacancyId())))
                .extracting(VacancyPayChangeWorker::getVacancyId, VacancyPayChangeWorker::getWorkerId)
                .containsExactly(tuple(plain.vacancyId(), plain.workerId()));
        assertThat(savedEvents()).contains(new PayrollChangeSavedEvent(VACANCY_PAY_CHANGE, result.changeId()));

        BusinessRuleException nothing = refused(BusinessRuleException.class, () -> service.move(command, superAdmin));
        if (others.isEmpty()) {
            assertThat(nothing).hasMessage("Nothing to move: none of the 4 running " + DAILY.label()
                    + " vacancies can move to version " + v2No + " from " + PayText.date(typeDate) + ".");
            assertThat(nothing.getFieldErrors()).containsExactly(
                    problem(null, "1 vacancy already on version " + v2No + " or a newer one."),
                    problem(null, "3 vacancies with a change already saved from " + PayText.date(typeDate)
                            + " or later."));
        } else {
            assertThat(nothing.getMessage()).startsWith("Nothing to move: none of the " + result.vacancies().size()
                    + " running " + DAILY.label() + " vacancies");
        }
    }

    /** The SKIP rows of {@code rows} counted by reason, in the order of the reasons, as {@code skippedByReason} is. */
    private static List<SkipCount> skipCounts(List<PayChangeVacancyRow> rows) {
        Map<PayChangeSkipReason, Integer> counts = new EnumMap<>(PayChangeSkipReason.class);
        rows.stream().filter(r -> r.outcome() == SKIP).forEach(r -> counts.merge(r.skipReason(), 1, Integer::sum));
        return counts.entrySet().stream().map(e -> new SkipCount(e.getKey(), e.getValue())).toList();
    }

    // ================================================================================================== lock break

    /**
     * A lock break sets Overtime Pay to 2.5× after 2 hours from a date two days ahead. The new period stays on version
     * 1, and every value but the broken one is exactly the published period's. The row is BROKEN, with a warning that
     * the later start lowers pay; the snapshot quotes the new value as the company's choice. The change names no
     * version. Its date is inside the reminder window, so the note says no reminder follows.
     */
    @Test
    void aLockBreak_addsAPeriodOnTheSameVersion_whereOnlyTheBrokenValueDiffers() {
        Assignment a = runningVacancy();
        LocalDate from = today().plusDays(2);
        BreakLockCommand command = new BreakLockCommand(a.vacancyId(), from, " Agreed  2.5x after 2 hours ",
                List.of(overtimeValue("2.5", 2)));

        PayChangePreviewView preview = service.previewBreak(command);
        PayChangeResultView result = saveBreak(command);

        assertThat(preview.kind()).isEqualTo(LOCK_BREAK);
        assertThat(preview.target()).as("a lock break moves to no version").isNull();
        assertThat(preview.money().notes()).as("an ordinary shift's quote holds no overtime").contains("Not in these"
                + " figures: " + overtimeName + " (per overtime hour), paid per event rather than per day (see each"
                + " vacancy's value changes).");
        assertThat(result.kind()).isEqualTo(LOCK_BREAK);
        assertThat(result.scope()).isEqualTo(VACANCY);
        assertThat(result.changed()).isEqualTo(1);
        assertThat(result.notes()).as("the test profile switches change notices off").containsExactly(
                "Company owners aren't emailed: change notices are switched off.",
                "Workers aren't messaged yet: 1 worker is recorded to tell.");
        assertThat(result.vacancies()).as("what the preview showed").isEqualTo(preview.vacancies());
        PayChangeVacancyRow row = only(result.vacancies());
        assertThat(row.outcome()).isEqualTo(CHANGE);
        assertThat(row.fromVersionNo()).isEqualTo(v1No);
        assertThat(row.toVersionNo()).isEqualTo(v1No);
        assertThat(row.valueChanges()).usingRecursiveFieldByFieldElementComparator(BY_AMOUNT).containsExactly(
                new PayValueChange(overtimeId, overtimeName, TIMES_UNIT, new BigDecimal(V1_OVERTIME),
                        new BigDecimal("2.5"), OVERTIME_DEFAULT_HOURS, 2, PayValueChangeReason.BROKEN));
        assertThat(row.warnings()).contains("This lowers pay for the vacancy's current workers: " + overtimeName
                + " starts after 2 h instead of " + OVERTIME_DEFAULT_HOURS + " h.");

        List<VacancyPayStructure> terms = periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId());
        assertThat(terms).extracting(VacancyPayStructure::getChangeKind, VacancyPayStructure::getEffectiveFrom,
                        VacancyPayStructure::getPayStructureVersionId, VacancyPayStructure::getVacancyPayChangeId)
                .containsExactly(tuple(PUBLISH, a.start(), v1Id, null),
                        tuple(LOCK_BREAK, from, v1Id, result.changeId()));
        VacancyPayStructure broken = terms.get(1);
        assertThat(broken.getReason()).isEqualTo("Agreed 2.5x after 2 hours");
        assertThat(broken.getChangedByAdminId()).isEqualTo(superAdmin);
        assertTheValuesAreTheQuotes(broken);
        Map<UUID, VacancyPayComponentValue> before = valuesOf(terms.get(0));
        Map<UUID, VacancyPayComponentValue> after = valuesOf(broken);
        assertThat(after.keySet()).as("the same components").isEqualTo(before.keySet());
        before.forEach((componentId, value) -> {
            if (!componentId.equals(overtimeId)) {
                assertThat(after.get(componentId).getValue()).isEqualByComparingTo(value.getValue());
                assertThat(after.get(componentId).getStartsAfterHours()).isEqualTo(value.getStartsAfterHours());
            }
        });
        assertThat(after.get(overtimeId).getValue()).isEqualByComparingTo("2.5");
        assertThat(after.get(overtimeId).getStartsAfterHours()).isEqualTo(2);
        JsonNode quote = quoteOf(broken);
        assertThat(quote.path("payStructureVersionId").asString()).isEqualTo(v1Id.toString());
        assertThat(quote.path("versionNo").intValue()).isEqualTo(v1No);
        assertThat(objectMapper.treeToValue(quote.path("asOf"), LocalDate.class)).isEqualTo(from);
        assertThat(valueUsed(quote, overtimeId).path("chosen").booleanValue())
                .as("the broken value is the company's choice now").isTrue();

        PayChangeView view = queries.view(result.changeId());
        assertThat(view.kind()).isEqualTo(LOCK_BREAK);
        assertThat(view.scope()).isEqualTo(VACANCY);
        assertThat(view.vacancyId()).isEqualTo(a.vacancyId());
        assertThat(view.payStructureVersionId()).as("a lock break names no version").isNull();
        assertThat(view.versionNo()).isNull();
        VacancyPayChangeDetails.Changed changed = only(view.details().changed());
        assertThat(changed.fromVersionId()).isEqualTo(v1Id);
        assertThat(changed.toVersionId()).isEqualTo(v1Id);
        assertThat(changed.valueChanges()).usingRecursiveFieldByFieldElementComparator(BY_AMOUNT)
                .containsExactlyElementsOf(row.valueChanges());
        assertThat(changeWorkers.findByVacancyPayChangeId(result.changeId()))
                .extracting(VacancyPayChangeWorker::getWorkerId).containsExactly(a.workerId());
        assertThat(savedEvents()).containsExactly(new PayrollChangeSavedEvent(VACANCY_PAY_CHANGE, result.changeId()));
    }

    /**
     * A lock break sets only company-choice values of the vacancy's own version, inside their limits, each once, and
     * must change something: every problem of one request comes back at once, on the field of its value
     * ({@code values[i].componentId}, {@code .value}, {@code .startsAfterHours}). Festival Pay waits for the festival
     * calendar. A request with more than 20 values can't be planned at all (400).
     */
    @Test
    void aLockBreak_refusesWhatItCantSet_onTheFieldOfEachValue() {
        Assignment a = runningVacancy();
        LocalDate from = today().plusDays(20);
        UUID unknown = UUID.randomUUID();

        BusinessRuleException several = refused(BusinessRuleException.class, () -> service.previewBreak(
                new BreakLockCommand(a.vacancyId(), from, null, Arrays.asList(
                        new BreakLockCommand.Value(festivalId, new BigDecimal("2.5"), null),
                        new BreakLockCommand.Value(bonusId, new BigDecimal("9"), null),
                        overtimeValue("3.5", 9),
                        new BreakLockCommand.Value(unknown, BigDecimal.ONE, null),
                        null,
                        overtimeValue("2.5", null)))));
        assertThat(several).hasMessage("The lock break has 7 problems. Fix them and try again.");
        assertThat(several.getStatus().value()).isEqualTo(422);
        assertThat(several.getFieldErrors()).containsExactly(
                problem("values[0].componentId",
                        "Festival Pay isn't set per vacancy yet: it comes with the festival calendar."),
                problem("values[1].componentId",
                        bonusName + " is fixed by the Pay Structure, so it can't be changed for one vacancy."),
                problem("values[2].value", overtimeName + " must be between 1× and 3×. To go outside them, activate"
                        + " a new Pay Structure version and move the vacancy."),
                problem("values[2].startsAfterHours", "Overtime must start after 0 to 4 hours."),
                problem("values[3].componentId", unknown + " is not on this vacancy's Pay Structure."),
                problem("values[4].componentId", "Choose a component."),
                problem("values[5].componentId", overtimeName + " is sent twice."));

        assertOneProblem(() -> service.previewBreak(new BreakLockCommand(a.vacancyId(), from, null, List.of())),
                "values", "Choose at least one value to change.");
        assertOneProblem(() -> service.previewBreak(overtimeBreak(a.vacancyId(), from, V1_OVERTIME, null)),
                "values[0].value", "That is the current value.");
        assertOneProblem(() -> service.previewBreak(overtimeBreak(a.vacancyId(), from, null, null)),
                "values[0].value", "Enter a value for " + overtimeName + ".");
        assertOneProblem(() -> service.previewBreak(overtimeBreak(a.vacancyId(), from, "2.12345", null)),
                "values[0].value", overtimeName + " can have at most 4 decimals.");
        assertOneProblem(() -> service.breakLock(overtimeBreak(a.vacancyId(), from, "0.5", null), superAdmin),
                "values[0].value", overtimeName + " must be between 1× and 3×. To go outside them, activate a new"
                        + " Pay Structure version and move the vacancy.");

        ValidationException tooMany = refused(ValidationException.class, () -> service.previewBreak(
                new BreakLockCommand(a.vacancyId(), from, null, Collections.nCopies(21, overtimeValue("2.5", null)))));
        assertThat(tooMany).hasMessage("Send at most 20 values in one lock break.");
        assertThat(tooMany.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId())).as("nothing saved").hasSize(1);
    }

    // ================================================================================================== previews

    /**
     * A preview of a vacancy move, a TYPE move and a lock break saves no row in any of the four pay terms tables and
     * publishes no change notice event, though each would change the vacancy.
     */
    @Test
    void previews_saveNothing_andPublishNothing() {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        Map<String, Long> before = payTermsRowCounts();

        PayChangePreviewView one = service.previewMove(moveOne(a, from));
        PayChangePreviewView type = service.previewMove(moveDaily(from));
        PayChangePreviewView lockBreak = service.previewBreak(overtimeBreak(a.vacancyId(), today().plusDays(20),
                "2.5", null));

        assertThat(one.toChange()).isEqualTo(1);
        assertThat(type.vacancies()).extracting(PayChangeVacancyRow::vacancyId).contains(a.vacancyId());
        assertThat(lockBreak.toChange()).isEqualTo(1);
        assertThat(payTermsRowCounts()).as("no row saved").isEqualTo(before);
        assertThat(savedEvents()).as("no change notice event").isEmpty();
    }

    // ================================================================================================== refusals

    /**
     * G1: a change starts tomorrow or later, never today or earlier, checked before anything is read (so no vacancy
     * is needed), on {@code effectiveFrom}. A save also needs a reason (at most 500 characters once cleaned); the
     * reason and the date are reported together. A preview needs no reason.
     */
    @Test
    void theDateMustBeTomorrowOrLater_andASaveNeedsAUsableReason() {
        LocalDate today = today();
        String fromTomorrow = VacancyPayChangePlanner.fromTomorrowText(today);
        UUID anyVacancy = UUID.randomUUID();
        for (LocalDate notAfterToday : List.of(today, today.minusDays(1))) {
            assertOneProblem(() -> service.previewMove(new MovePayTermsCommand(VACANCY, anyVacancy, v2Id,
                    notAfterToday, null)), "effectiveFrom", fromTomorrow);
            assertOneProblem(() -> service.previewBreak(overtimeBreak(anyVacancy, notAfterToday, "2.5", null)),
                    "effectiveFrom", fromTomorrow);
        }

        BusinessRuleException both = refused(BusinessRuleException.class, () -> service.move(
                new MovePayTermsCommand(VACANCY, anyVacancy, v2Id, today, " \t "), superAdmin));
        assertThat(both).hasMessage("The change has 2 problems. Fix them and try again.");
        assertThat(both.getFieldErrors()).containsExactly(problem("reason", VacancyPayChangeService.REASON_REQUIRED),
                problem("effectiveFrom", fromTomorrow));
        assertOneProblem(() -> service.breakLock(new BreakLockCommand(anyVacancy, today.plusDays(1), null,
                List.of(overtimeValue("2.5", null))), superAdmin), "reason", VacancyPayChangeService.REASON_REQUIRED);
        assertOneProblem(() -> service.move(new MovePayTermsCommand(VACANCY, anyVacancy, v2Id, today.plusDays(1),
                "x".repeat(501)), superAdmin), "reason", "Keep the reason to 500 characters or fewer.");
    }

    /**
     * G5 and the vacancy: the version moved to must be ACTIVE (a draft is refused on {@code payStructureVersionId})
     * and start on or before the date (refused on {@code effectiveFrom}); and the one vacancy must run on the date
     * (refused with no field: the date or the vacancy may be wrong). The draft is made in a transaction rolled back
     * afterwards, so Daily never really has one.
     */
    @Test
    void aMove_isRefused_whenTheVersionIsADraft_orStartsAfterTheDate_orTheVacancyIsntRunning() {
        Assignment a = runningVacancy();
        Assignment endsEarlier = vacancy(today().minusDays(30), v2From.minusDays(10));

        LocalDate dayBefore = v2From.minusDays(1);
        String startsLater = DAILY.label() + " version " + v2No + " starts on " + PayText.date(v2From)
                + ": pick that date or later.";
        assertOneProblem(() -> service.previewMove(moveOne(a, dayBefore)), "effectiveFrom", startsLater);
        assertOneProblem(() -> service.move(moveOne(a, dayBefore), superAdmin), "effectiveFrom", startsLater);

        String notRunning = "This vacancy isn't running on " + PayText.date(v2From) + ": it ends before then, or it is"
                + " no longer published.";
        BusinessRuleException ended = refused(BusinessRuleException.class,
                () -> service.previewMove(moveOne(endsEarlier, v2From)));
        assertThat(ended).hasMessage(notRunning);
        assertThat(ended.getFieldErrors()).isNull();
        BusinessRuleException endedBreak = refused(BusinessRuleException.class, () -> service.breakLock(
                overtimeBreak(endsEarlier.vacancyId(), v2From, "2.5", null), superAdmin));
        assertThat(endedBreak).hasMessage(notRunning);

        rolledBack(() -> {
            PayStructureVersionResponse draft = client.start(dailyStructureId).draft();
            String isDraft = DAILY.label() + " version " + draft.versionNo() + " is a draft: activate it first.";
            assertOneProblem(() -> service.previewMove(new MovePayTermsCommand(VACANCY, a.vacancyId(),
                    draft.versionId(), v2From, null)), "payStructureVersionId", isDraft);
            return null;
        });
        assertThat(client.structure(DAILY).draft()).as("the draft was rolled back").isNull();
        assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId())).as("nothing saved").hasSize(1);
    }

    /**
     * G2, append-only: a change starts after the vacancy's latest period starts. A vacancy whose pay terms start after
     * the date is skipped in the preview (DATE_NOT_AFTER_CURRENT, so no money to work out), and a move or a lock break
     * on that date, or on the start date itself, is refused on {@code effectiveFrom}.
     */
    @Test
    void aDateNotAfterTheLatestPeriodsStart_isRefused_forAMoveAndALockBreak() {
        LocalDate termsStart = v2From.plusDays(30);
        Assignment later = vacancy(termsStart, vacancyEnd);
        LocalDate from = v2From.plusDays(10);
        String startsLater = "Its pay terms start on " + PayText.date(termsStart) + ": pick a later date.";

        PayChangePreviewView preview = service.previewMove(moveOne(later, from));

        assertThat(preview.toChange()).isZero();
        assertThat(preview.skippedByReason()).containsExactly(new SkipCount(DATE_NOT_AFTER_CURRENT, 1));
        PayChangeVacancyRow row = only(preview.vacancies());
        assertThat(row.outcome()).isEqualTo(SKIP);
        assertThat(row.skipReason()).isEqualTo(DATE_NOT_AFTER_CURRENT);
        assertThat(row.skipText()).isEqualTo(startsLater);
        assertThat(row.fromVersionNo()).isEqualTo(v1No);
        assertThat(row.toVersionNo()).isEqualTo(v2No);
        assertThat(preview.impact().vacancies()).isZero();
        assertThat(preview.money().notes()).containsExactly(VacancyPayChangePlanner.NO_MONEY);

        assertOneProblem(() -> service.move(moveOne(later, from), superAdmin), "effectiveFrom", startsLater);
        assertOneProblem(() -> service.move(moveOne(later, termsStart), superAdmin), "effectiveFrom", startsLater);
        assertOneProblem(() -> service.breakLock(overtimeBreak(later.vacancyId(), from, "2.5", null), superAdmin),
                "effectiveFrom", startsLater);
        assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(later.vacancyId())).as("nothing saved").hasSize(1);
    }

    /**
     * Saving the same move twice: the second finds the first change already saved on its date (a 422 skip on
     * {@code effectiveFrom}), and an earlier date is refused the same way (cancel the change first). From a later
     * date the vacancy is already on version 2 ({@code payStructureVersionId}). One MOVE period stays.
     */
    @Test
    void savingTheSameMoveTwice_refusesTheSecond_andALaterDateFindsTheVacancyAlreadyMoved() {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        saveMove(moveOne(a, from));
        String alreadySaved = "A change from " + PayText.date(from) + " is already saved: pick a later date, or cancel"
                + " that change first.";
        String alreadyOn = "Already on " + DAILY.label() + " version " + v2No + ".";

        assertOneProblem(() -> service.move(moveOne(a, from), superAdmin), "effectiveFrom", alreadySaved);
        assertOneProblem(() -> service.move(moveOne(a, from.minusDays(1)), superAdmin), "effectiveFrom",
                alreadySaved);
        assertOneProblem(() -> service.move(moveOne(a, from.plusDays(1)), superAdmin), "payStructureVersionId",
                alreadyOn);
        assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId()))
                .extracting(VacancyPayStructure::getChangeKind).containsExactly(PUBLISH, MOVE);
    }

    /**
     * C1: two Super Admins save the same move for one vacancy at the same moment, each in its own thread and
     * transaction, started together through a {@link CountDownLatch}. Saves take turns (an advisory lock): the second
     * finds the vacancy's pay terms changed while it was saving (409), or, when it planned after the first committed,
     * the first change already saved on the date (422). Never two periods, never two change rows, never a 500.
     */
    @Test
    void twoSavesOfOneMoveAtOnce_leaveExactlyOnePeriod() throws Exception {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        MovePayTermsCommand command = moveOne(a, from);

        List<Attempt> attempts = race(() -> service.move(command, superAdmin), () -> service.move(command, superAdmin));

        attempts.stream().filter(Attempt::succeeded).forEach(attempt -> changeIds.add(attempt.result().changeId()));
        assertThat(attempts.stream().filter(Attempt::succeeded).count()).as("exactly one save wins: %s", attempts)
                .isEqualTo(1);
        UUID winner = attempts.stream().filter(Attempt::succeeded).findFirst().orElseThrow().result().changeId();
        Throwable loser = attempts.stream().filter(attempt -> !attempt.succeeded()).findFirst().orElseThrow()
                .failure();
        if (loser instanceof ConflictException conflict) {
            assertThat(conflict).hasMessage(VacancyPayChangeWriter.ONE_CHANGED_WHILE_SAVING);
            assertThat(conflict.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        } else {
            assertThat(loser).as("the other is a 409 or a 422, never a 500").isInstanceOf(BusinessRuleException.class)
                    .hasMessage("A change from " + PayText.date(from) + " is already saved: pick a later date, or"
                            + " cancel that change first.");
        }
        assertThat(count("SELECT count(*) FROM vacancy_pay_structure WHERE vacancy_id = ? AND change_kind = 'MOVE'",
                a.vacancyId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM vacancy_pay_change WHERE vacancy_id = ?", a.vacancyId())).isEqualTo(1);
        assertThat(periods.findByVacancyPayChangeId(winner)).extracting(VacancyPayStructure::getVacancyId)
                .containsExactly(a.vacancyId());
    }

    /**
     * The writer's re-check under the lock, made deterministic: a TYPE move of two vacancies is planned, a lock break
     * of one of them commits from another thread, then the plan is written. The write skips that vacancy
     * ({@code CHANGED_WHILE_SAVING}) and saves the other; the counts, the details and the workers to tell leave the
     * skipped one out. The move is rolled back; the lock break is deleted after the test.
     */
    @Test
    void aTypeMove_skipsAVacancyWhoseTermsChangedAfterThePlan_andSavesTheOther() {
        Assignment changedMeanwhile = runningVacancy();
        Assignment untouched = runningVacancy();
        LocalDate from = v2From.plusDays(5);

        rolledBack(() -> {
            VacancyPayChangePlanner.Plan plan = onlyRowsOf(planner.planMove(moveDaily(from), today(), false),
                    changedMeanwhile, untouched);
            assertThat(plan.changing()).as("both can move when planned").hasSize(2);
            committedElsewhere(() -> saveBreak(overtimeBreak(changedMeanwhile.vacancyId(), today().plusDays(20),
                    "2.5", null)));

            PayChangeResultView result = writer.write(plan, superAdmin, REASON);

            assertThat(result.changed()).isEqualTo(1);
            assertThat(result.skipped()).isEqualTo(1);
            assertThat(result.skippedByReason()).containsExactly(new SkipCount(CHANGED_WHILE_SAVING, 1));
            assertThat(result.workersToNotify()).as("the skipped vacancy's worker isn't told").isEqualTo(1);
            assertThat(result.companiesToNotify()).isEqualTo(1);
            Map<UUID, PayChangeVacancyRow> rows = byVacancy(result.vacancies());
            assertThat(rows.get(untouched.vacancyId()).outcome()).isEqualTo(CHANGE);
            PayChangeVacancyRow skipped = rows.get(changedMeanwhile.vacancyId());
            assertThat(skipped.outcome()).isEqualTo(SKIP);
            assertThat(skipped.skipReason()).isEqualTo(CHANGED_WHILE_SAVING);
            assertThat(skipped.skipText()).isEqualTo(VacancyPayChangePlanner.CHANGED_WHILE_SAVING_TEXT);
            PayChangeView view = queries.view(result.changeId());
            assertThat(view.vacanciesChanged()).isEqualTo(1);
            assertThat(view.vacanciesSkipped()).isEqualTo(1);
            assertThat(view.workersToNotify()).isEqualTo(1);
            assertThat(view.details().skipped()).extracting(VacancyPayChangeDetails.Skipped::vacancyId,
                    VacancyPayChangeDetails.Skipped::reason).containsExactly(tuple(changedMeanwhile.vacancyId(),
                    CHANGED_WHILE_SAVING));
            assertThat(periods.findByVacancyPayChangeId(result.changeId()))
                    .extracting(VacancyPayStructure::getVacancyId).containsExactly(untouched.vacancyId());
            assertThat(changeWorkers.findByVacancyPayChangeId(result.changeId()))
                    .extracting(VacancyPayChangeWorker::getWorkerId).containsExactly(untouched.workerId());
            return null;
        });
    }

    /**
     * When every vacancy of a planned TYPE move changes before the plan is written, the write is a 409 and saves
     * nothing; a one-vacancy move whose vacancy gets a lock break from another date meanwhile is a 409 too (the unique
     * date can't catch that one).
     */
    @Test
    void aPlanWhoseEveryVacancyChangedMeanwhile_isRefused_asIsAOneVacancyMoveAfterABreakOnAnotherDate() {
        Assignment first = runningVacancy();
        Assignment second = runningVacancy();
        LocalDate from = v2From.plusDays(5);

        rolledBack(() -> {
            VacancyPayChangePlanner.Plan typePlan = onlyRowsOf(planner.planMove(moveDaily(from), today(), false),
                    first, second);
            VacancyPayChangePlanner.Plan onePlan = planner.planMove(moveOne(first, from), today(), false);
            committedElsewhere(() -> {
                saveBreak(overtimeBreak(first.vacancyId(), today().plusDays(20), "2.5", null));
                saveBreak(overtimeBreak(second.vacancyId(), today().plusDays(21), "2.5", null));
            });

            assertThat(refused(ConflictException.class, () -> writer.write(typePlan, superAdmin, REASON)))
                    .hasMessage(VacancyPayChangeWriter.EVERY_CHANGED_WHILE_SAVING);
            assertThat(refused(ConflictException.class, () -> writer.write(onePlan, superAdmin, REASON)))
                    .hasMessage(VacancyPayChangeWriter.ONE_CHANGED_WHILE_SAVING);
            return null;
        });

        assertThat(count("SELECT count(*) FROM vacancy_pay_structure WHERE vacancy_id IN (?, ?) "
                + "AND change_kind = 'MOVE'", first.vacancyId(), second.vacancyId())).as("no move saved").isZero();
    }

    /** A plan whose date is no longer after today when it is written (midnight passed) is refused on the date. */
    @Test
    void aPlanWhoseDateIsNoLongerAhead_isRefusedOnTheDate() {
        Assignment a = runningVacancy();

        rolledBack(() -> {
            VacancyPayChangePlanner.Plan planned = planner.planMove(moveOne(a, v2From.plusDays(5)), today(), false);
            VacancyPayChangePlanner.Plan stale = new VacancyPayChangePlanner.Plan(planned.kind(), planned.scope(),
                    today(), planned.vacancyType(), planned.vacancyId(), planned.target(), planned.rows(), null);
            String message = "It is now " + PayText.date(today()) + ": pick a date from tomorrow ("
                    + PayText.date(today().plusDays(1)) + ") or later.";

            BusinessRuleException refusal = refused(BusinessRuleException.class,
                    () -> writer.write(stale, superAdmin, REASON));

            assertThat(refusal).hasMessage(message);
            assertThat(refusal.getFieldErrors()).containsExactly(problem("effectiveFrom", message));
            return null;
        });
    }

    // ================================================================================================== checks (AW-2)

    /**
     * AW-2's minimum-wage rule, first half: from the date the minimum wage is 1,000 a day, which the 500 a day rate
     * can't carry on version 1 either. The change doesn't cause the failure, so it is a warning (the automatic top-up
     * pays the difference) and the move saves, its quote holding the failure as a warning, not a block. The wage is
     * saved in a transaction rolled back afterwards.
     */
    @Test
    void aMinimumWageFailureTheCurrentTermsAlreadyHave_isAWarning_andTheMoveSaves() {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        UUID state = companies.addressStateIdIfBelongsToCompany(a.companyId(), a.companyAddressId()).orElseThrow();
        UUID skillCategory = designations.get(a.designationId()).skillCategoryId();
        String warning = "Its current terms are already below the minimum wage on " + PayText.date(from) + ", so this"
                + " isn't refused: the automatic top-up pays its workers the difference. Raise the pay rate to clear"
                + " it.";

        PayChangeResultView saved = rolledBack(() -> {
            minimumWageRates.saveAndFlush(new MinimumWageRate(state, skillCategory, HIGH_WAGE, v2From));
            PayChangeVacancyRow previewed = only(service.previewMove(moveOne(a, from)).vacancies());
            assertThat(previewed.outcome()).isEqualTo(CHANGE);
            assertThat(previewed.blocks()).isEmpty();
            assertThat(previewed.warnings()).contains(warning);
            PayChangeResultView result = service.move(moveOne(a, from), superAdmin);
            JsonNode snapshot = quoteOf(latestPeriod(a));
            assertThat(snapshot.path("blocks").size()).as("the saved quote lists no block the move wasn't refused by")
                    .isZero();
            List<String> snapshotWarnings = new ArrayList<>();
            snapshot.path("warnings").forEach(w -> snapshotWarnings.add(w.asString()));
            assertThat(snapshotWarnings).as("the failure is the saved quote's warning").contains(warning);
            return result;
        });

        assertThat(saved.changed()).isEqualTo(1);
        assertThat(only(saved.vacancies()).warnings()).contains(warning);
        assertThat(count("SELECT count(*) FROM vacancy_pay_change WHERE id = ?", saved.changeId()))
                .as("rolled back with the wage").isZero();
    }

    /**
     * AW-2's minimum-wage rule, second half: a pay rate between the lowest lawful rate under version 1 and under
     * version 2 (Bonus 15% leaves less of the rate as wages) passes on the vacancy's current terms and fails on the
     * new ones, on the change date. The change causes the failure, so the vacancy is BLOCKED in the preview and the
     * save is refused with the quote's own message. The rates are read from the engine, then set on the vacancy.
     */
    @Test
    void aMinimumWageFailureTheChangeCauses_isRefused() {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        BigDecimal v1Lowest = lowestLawfulRate(a, v1Id, from);
        BigDecimal v2Lowest = lowestLawfulRate(a, v2Id, from);
        assertThat(v2Lowest).as("version 2's higher Bonus raises the lowest lawful Daily rate")
                .isGreaterThan(v1Lowest);
        BigDecimal rate = v1Lowest.add(v2Lowest).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
        jdbc.update("UPDATE vacancy SET pay_rate = ? WHERE id = ?", rate, a.vacancyId());
        VacancyPayQuote onV1 = payTerms.quoteChange(v1Id, facts(a, rate), List.of(), from);
        VacancyPayQuote onV2 = payTerms.quoteChange(v2Id, facts(a, rate), List.of(), from);
        assertThat(onV1.minimumWage().passed()).as("version 1 pays the minimum wage at %s", rate).isTrue();
        assertThat(onV2.minimumWage().passed()).as("version 2 doesn't at %s", rate).isFalse();
        String block = onV2.minimumWage().message();

        PayChangePreviewView preview = service.previewMove(moveOne(a, from));

        assertThat(preview.toChange()).isZero();
        assertThat(preview.skippedByReason()).containsExactly(new SkipCount(BLOCKED, 1));
        PayChangeVacancyRow row = only(preview.vacancies());
        assertThat(row.outcome()).isEqualTo(SKIP);
        assertThat(row.skipReason()).isEqualTo(BLOCKED);
        assertThat(row.blocks()).containsExactly(block);
        assertThat(row.skipText()).isEqualTo(block);
        assertOneProblem(() -> service.move(moveOne(a, from), superAdmin), null, block);
        assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId())).as("nothing saved").hasSize(1);
    }

    /**
     * AW-2's gross pay cap, as at publish: with the designation capped at 100 a day, the moved vacancy's gross pay is
     * over it. Under the seeded WARN it is a warning and the vacancy moves; with BLOCK from the date it is BLOCKED and
     * the save is refused. The cap and the setting are made in a transaction rolled back afterwards.
     */
    @Test
    void aGrossPayCapOverrun_warnsUnderWarn_andBlocksUnderBlock() {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        String overCap = "exceeds this designation's maximum daily gross pay cap (100.00).";

        rolledBack(() -> {
            jdbc.update("UPDATE designation SET max_daily_gross_pay_cap = ? WHERE id = ?", new BigDecimal("100.00"),
                    a.designationId());
            PayChangeVacancyRow warned = only(service.previewMove(moveOne(a, from)).vacancies());
            assertThat(warned.outcome()).isEqualTo(CHANGE);
            assertThat(warned.warnings()).anySatisfy(w -> assertThat(w).startsWith("Gross pay per day (")
                    .endsWith(overCap + " Allowed because GROSS_PAY_CAP_ENFORCEMENT is WARN."));

            jdbc.update("INSERT INTO payroll_setting (id, setting_key, effective_from, status, value_text, reason) "
                            + "VALUES (?, 'GROSS_PAY_CAP_ENFORCEMENT', ?, 'ACTIVE', 'BLOCK', ?)", UUID.randomUUID(),
                    v2From, "Step 2e test: block over the cap");
            PayChangeVacancyRow blocked = only(service.previewMove(moveOne(a, from)).vacancies());
            assertThat(blocked.outcome()).isEqualTo(SKIP);
            assertThat(blocked.skipReason()).isEqualTo(BLOCKED);
            String block = only(blocked.blocks());
            assertThat(block).startsWith("Gross pay per day (").endsWith(overCap);
            assertThat(blocked.skipText()).isEqualTo(block);
            assertOneProblem(() -> service.move(moveOne(a, from), superAdmin), null, block);
            return null;
        });
    }

    // ================================================================================================== cancel

    /**
     * AW-4: cancelling a change before its date deletes its periods with their values, so the vacancy is back on its
     * published terms; the change row stays as CANCELLED with who, when and why (cleaned), and the withdrawal event is
     * published. The date is then free for a new change.
     */
    @Test
    void aCancel_deletesTheChangesPeriods_keepsTheChangeAsCancelled_andWithdrawsTheNotice() {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        PayChangeResultView saved = saveMove(moveOne(a, from));
        UUID movedPeriodId = only(periods.findByVacancyPayChangeId(saved.changeId())).getId();

        PayChangeView cancelled = service.cancel(saved.changeId(), "  Wrong \t date ", superAdmin);

        assertThat(cancelled.id()).isEqualTo(saved.changeId());
        assertThat(cancelled.status()).isEqualTo(CANCELLED);
        assertThat(cancelled.cancelledAt()).isNotNull();
        assertThat(cancelled.cancelledBy().id()).isEqualTo(superAdmin);
        assertThat(cancelled.cancelledBy().name()).isEqualTo(ACTOR_NAME);
        assertThat(cancelled.cancelReason()).isEqualTo("Wrong date");
        assertThat(cancelled.reason()).as("the change's own reason stays").isEqualTo(REASON);
        assertThat(cancelled.details().changed()).extracting(VacancyPayChangeDetails.Changed::vacancyId)
                .containsExactly(a.vacancyId());
        assertThat(queries.view(saved.changeId()).status()).isEqualTo(CANCELLED);
        assertThat(periods.findByVacancyPayChangeId(saved.changeId())).as("its periods are gone").isEmpty();
        assertThat(count("SELECT count(*) FROM vacancy_pay_component_value WHERE vacancy_pay_structure_id = ?",
                movedPeriodId)).as("with their values").isZero();
        assertThat(periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId()))
                .extracting(VacancyPayStructure::getChangeKind).containsExactly(PUBLISH);
        assertThat(withdrawnEvents())
                .containsExactly(new PayrollChangeWithdrawnEvent(VACANCY_PAY_CHANGE, saved.changeId()));

        assertThat(saveMove(moveOne(a, from)).changed()).as("the date is free again").isEqualTo(1);
    }

    /**
     * A cancel is refused while a later change of one of its vacancies is saved (cancel that first: it names the
     * vacancy), once the change is cancelled, and once its date has come (here the change row is dated today, as if
     * it had). A refused cancel changes nothing.
     */
    @Test
    void aCancel_isRefused_whileALaterChangeIsSaved_onceCancelled_andOnceItsDateHasCome() {
        Assignment a = runningVacancy();
        LocalDate from = v2From.plusDays(5);
        UUID moved = saveMove(moveOne(a, from)).changeId();
        UUID broken = saveBreak(overtimeBreak(a.vacancyId(), from.plusDays(5), "2.5", null)).changeId();

        BusinessRuleException later = refused(BusinessRuleException.class,
                () -> service.cancel(moved, REASON, superAdmin));
        assertThat(later).hasMessage("A later change is saved for " + codeOf(a) + ": cancel it first.");
        assertThat(later.getStatus().value()).isEqualTo(422);

        assertThat(service.cancel(broken, REASON, superAdmin).status()).as("the later change first")
                .isEqualTo(CANCELLED);
        BusinessRuleException again = refused(BusinessRuleException.class,
                () -> service.cancel(broken, REASON, superAdmin));
        assertThat(again).hasMessage("This change is already cancelled.");

        jdbc.update("UPDATE vacancy_pay_change SET effective_from = ? WHERE id = ?", today(), moved);
        BusinessRuleException started = refused(BusinessRuleException.class,
                () -> service.cancel(moved, REASON, superAdmin));
        assertThat(started).hasMessage("This change started on " + PayText.date(today()) + ", so it can't be"
                + " cancelled: make a new change instead.");
        assertThat(queries.view(moved).status()).isEqualTo(SAVED);
        assertThat(periods.findByVacancyPayChangeId(moved)).as("its period stays").hasSize(1);
    }

    // ================================================================================================== 404 and 400

    /**
     * Unknown ids are 404: the version moved to, the one vacancy (it has no pay terms), the change to view or cancel.
     * A cancel's reason is checked first (422). A command whose scope, vacancy, version, date or values can't be
     * planned at all is 400, with its message and no field problems.
     */
    @Test
    void unknownIds_are404_andCommandsThatCantBePlanned_are400() {
        UUID unknown = UUID.randomUUID();
        BreakLockCommand.Value value = overtimeValue("2.5", null);

        ResourceNotFoundException version = refused(ResourceNotFoundException.class,
                () -> service.previewMove(new MovePayTermsCommand(TYPE, null, unknown, v2From, null)));
        assertThat(version).hasMessage("No Pay Structure version " + unknown + ".");
        assertThat(version.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(refused(ResourceNotFoundException.class,
                () -> service.previewMove(new MovePayTermsCommand(VACANCY, unknown, v2Id, v2From, null))))
                .hasMessage(VacancyPayTermsServiceImpl.NO_PAY_TERMS);
        assertThat(refused(ResourceNotFoundException.class,
                () -> service.move(new MovePayTermsCommand(VACANCY, unknown, v2Id, v2From, REASON), superAdmin)))
                .hasMessage(VacancyPayTermsServiceImpl.NO_PAY_TERMS);
        assertThat(refused(ResourceNotFoundException.class,
                () -> service.previewBreak(new BreakLockCommand(unknown, v2From, null, List.of(value)))))
                .hasMessage(VacancyPayTermsServiceImpl.NO_PAY_TERMS);
        assertThat(refused(ResourceNotFoundException.class, () -> queries.view(unknown)))
                .hasMessage("No pay terms change " + unknown + ".");
        assertThat(refused(ResourceNotFoundException.class, () -> service.cancel(unknown, REASON, superAdmin)))
                .hasMessage("No pay terms change " + unknown + ".");
        assertOneProblem(() -> service.cancel(unknown, "  ", superAdmin), "reason",
                VacancyPayChangeService.REASON_REQUIRED);

        assertCantBePlanned(() -> service.previewMove(new MovePayTermsCommand(VACANCY, null, v2Id, v2From, null)),
                VacancyPayChangeService.SCOPE_SHAPE);
        assertCantBePlanned(() -> service.move(new MovePayTermsCommand(TYPE, unknown, v2Id, v2From, REASON),
                superAdmin), VacancyPayChangeService.SCOPE_SHAPE);
        assertCantBePlanned(() -> service.previewMove(new MovePayTermsCommand(null, null, v2Id, v2From, null)),
                "Send scope: VACANCY or TYPE.");
        assertCantBePlanned(() -> service.previewMove(new MovePayTermsCommand(TYPE, null, null, v2From, null)),
                "Send payStructureVersionId: the version to move to.");
        assertCantBePlanned(() -> service.previewMove(new MovePayTermsCommand(TYPE, null, v2Id, null, null)),
                "Send effectiveFrom: the first day of the new terms.");
        assertCantBePlanned(() -> service.previewBreak(new BreakLockCommand(null, v2From, null, List.of(value))),
                "Send the vacancy whose lock to break.");
        assertCantBePlanned(() -> service.breakLock(new BreakLockCommand(unknown, null, REASON, List.of(value)),
                superAdmin), "Send effectiveFrom: the first day of the new values.");
    }

    // ================================================================================================== fixtures

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    /**
     * A one-worker Daily vacancy of the fixture's company at {@link #DAILY_RATE}, published on version 1, its pay terms
     * from {@code start}.
     */
    private Assignment vacancy(LocalDate start, LocalDate end) {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAILY_RATE, start, end, false, null,
                null, false);
        myVacancyIds.add(a.vacancyId());
        return a;
    }

    /** A vacancy that started five days ago and runs past every move date. */
    private Assignment runningVacancy() {
        return vacancy(today().minusDays(5), vacancyEnd);
    }

    /**
     * Makes Overtime Pay a value and hours the company chose: the published period's row is set to them, as if picked
     * at publish (the period holds the values in force, so a move reads them there).
     */
    private void chooseOvertime(Assignment a, String value, int hours) {
        int updated = jdbc.update("UPDATE vacancy_pay_component_value SET value = ?, starts_after_hours = ? "
                + "WHERE pay_component_id = ? AND vacancy_pay_structure_id IN "
                + "(SELECT id FROM vacancy_pay_structure WHERE vacancy_id = ?)", new BigDecimal(value), hours,
                overtimeId, a.vacancyId());
        assertThat(updated).as("the published period holds Overtime Pay").isEqualTo(1);
    }

    /** Ends the vacancy's one assignment now, so the vacancy runs with no worker. */
    private void endAssignment(Assignment a) {
        jdbc.update("UPDATE vacancy_application SET assignment_ended_at = now(), assignment_ended_reason = ? "
                + "WHERE id = ?", "DAY1_NO_SHOW", a.applicationId());
    }

    private MovePayTermsCommand moveOne(Assignment a, LocalDate from) {
        return new MovePayTermsCommand(VACANCY, a.vacancyId(), v2Id, from, REASON);
    }

    private MovePayTermsCommand moveDaily(LocalDate from) {
        return new MovePayTermsCommand(TYPE, null, v2Id, from, REASON);
    }

    private BreakLockCommand overtimeBreak(UUID vacancyId, LocalDate from, String value, Integer hours) {
        return new BreakLockCommand(vacancyId, from, REASON, List.of(overtimeValue(value, hours)));
    }

    private BreakLockCommand.Value overtimeValue(String value, Integer hours) {
        return new BreakLockCommand.Value(overtimeId, value == null ? null : new BigDecimal(value), hours);
    }

    /** Saves a move and remembers the change, so {@link #deleteTheTestsOwnRows} deletes it. */
    private PayChangeResultView saveMove(MovePayTermsCommand command) {
        PayChangeResultView result = service.move(command, superAdmin);
        changeIds.add(result.changeId());
        return result;
    }

    /** Saves a lock break and remembers the change, so {@link #deleteTheTestsOwnRows} deletes it. */
    private PayChangeResultView saveBreak(BreakLockCommand command) {
        PayChangeResultView result = service.breakLock(command, superAdmin);
        changeIds.add(result.changeId());
        return result;
    }

    /** The fixed Bonus every move from version 1 to version 2 changes. */
    private PayValueChange bonusRaised() {
        return new PayValueChange(bonusId, bonusName, PERCENT_UNIT, new BigDecimal(V1_BONUS), new BigDecimal(V2_BONUS),
                null, null, PayValueChangeReason.FIXED_VALUE_CHANGED);
    }

    /** Overtime Pay of a vacancy left at version 1's default: version 2's default, its hours unchanged. */
    private PayValueChange overtimeDefaultLowered() {
        return new PayValueChange(overtimeId, overtimeName, TIMES_UNIT, new BigDecimal(V1_OVERTIME),
                new BigDecimal(V2_OVERTIME), OVERTIME_DEFAULT_HOURS, OVERTIME_DEFAULT_HOURS,
                PayValueChangeReason.NEW_DEFAULT);
    }

    private String overtimeLoweredWarning() {
        return "This lowers " + overtimeName + " for the vacancy's current workers: " + V1_OVERTIME + " → "
                + V2_OVERTIME + " " + TIMES_UNIT + ".";
    }

    /** What the vacancy module sends for one of the fixture's vacancies, at {@code rate}. */
    private static VacancyPayFacts facts(Assignment a, BigDecimal rate) {
        return new VacancyPayFacts(a.payType(), a.companyId(), a.companyAddressId(), a.designationId(), rate,
                SHIFT_START, SHIFT_END, LUNCH_MINUTES, false, Set.of(DayOfWeek.SUNDAY), false, List.of(), null, null);
    }

    /** The lowest Daily rate that pays the minimum wage on {@code date} under the version, from a failing quote. */
    private BigDecimal lowestLawfulRate(Assignment a, UUID versionId, LocalDate date) {
        VacancyPayQuote quote = payTerms.quoteChange(versionId, facts(a, UNLAWFUL_RATE), List.of(), date);
        assertThat(quote.minimumWage().passed()).as("%s a day is below the minimum wage", UNLAWFUL_RATE).isFalse();
        return quote.minimumWage().minimumPayRate();
    }

    /** {@code plan} with only these vacancies' rows: a Daily vacancy another class left running is planned too. */
    private static VacancyPayChangePlanner.Plan onlyRowsOf(VacancyPayChangePlanner.Plan plan, Assignment... vacancies) {
        Set<UUID> ids = Arrays.stream(vacancies).map(Assignment::vacancyId).collect(Collectors.toSet());
        return new VacancyPayChangePlanner.Plan(plan.kind(), plan.scope(), plan.effectiveFrom(), plan.vacancyType(),
                plan.vacancyId(), plan.target(),
                plan.rows().stream().filter(r -> ids.contains(r.vacancy().vacancyId())).toList(), plan.money());
    }

    /**
     * Runs {@code work} on another thread, so in a transaction of its own, and waits until it has committed: a change
     * another admin saves while this thread's plan waits to be written.
     */
    private static void committedElsewhere(Runnable work) {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit(work).get(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("The other thread's save failed", e);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Runs {@code body} in a transaction that is always rolled back: a switch made in it is seen by the service calls
     * inside (they join the transaction) and by no other test.
     */
    private <T> T rolledBack(Supplier<T> body) {
        return tx.execute(status -> {
            status.setRollbackOnly();
            return body.get();
        });
    }

    // ================================================================================================== reads

    private String codeOf(Assignment a) {
        return jdbc.queryForObject("SELECT vacancy_code FROM vacancy WHERE id = ?", String.class, a.vacancyId());
    }

    private VacancyPayStructure latestPeriod(Assignment a) {
        List<VacancyPayStructure> terms = periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId());
        return terms.get(terms.size() - 1);
    }

    private Map<UUID, VacancyPayComponentValue> valuesOf(VacancyPayStructure period) {
        return periodValues.findByVacancyPayStructureId(period.getId()).stream()
                .collect(Collectors.toMap(VacancyPayComponentValue::getPayComponentId, Function.identity()));
    }

    private JsonNode quoteOf(VacancyPayStructure period) {
        return objectMapper.readTree(period.getQuoteSnapshot());
    }

    private static JsonNode valueUsed(JsonNode quote, UUID componentId) {
        for (JsonNode used : quote.path("valuesUsed")) {
            if (componentId.toString().equals(used.path("componentId").asString())) {
                return used;
            }
        }
        throw new AssertionError("The quote used no value of " + componentId);
    }

    /**
     * The period holds exactly the values its quote used ({@code valuesUsed} of the snapshot): one row per value, the
     * same amount and the same "starts after" hours.
     */
    private void assertTheValuesAreTheQuotes(VacancyPayStructure period) {
        JsonNode used = quoteOf(period).path("valuesUsed");
        Map<UUID, VacancyPayComponentValue> saved = valuesOf(period);
        assertThat(used.size()).as("the quote used values").isPositive();
        assertThat(saved).as("one saved value per value the quote used").hasSize(used.size());
        for (JsonNode value : used) {
            String name = value.path("name").asString();
            VacancyPayComponentValue row = saved.get(UUID.fromString(value.path("componentId").asString()));
            assertThat(row).as("the saved value of %s", name).isNotNull();
            assertThat(row.getValue()).as(name).isEqualByComparingTo(value.path("value").decimalValue());
            JsonNode hours = value.path("startsAfterHours");
            assertThat(row.getStartsAfterHours()).as("%s's hours", name)
                    .isEqualTo(hours.isNull() || hours.isMissingNode() ? null : hours.intValue());
        }
    }

    /** The rows of the four pay terms tables, by table. */
    private Map<String, Long> payTermsRowCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : List.of("vacancy_pay_change", "vacancy_pay_change_worker", "vacancy_pay_structure",
                "vacancy_pay_component_value")) {
            counts.put(table, count("SELECT count(*) FROM " + table));
        }
        return counts;
    }

    /** The change notice events of pay terms changes the test's thread published. */
    private List<PayrollChangeSavedEvent> savedEvents() {
        return events.stream(PayrollChangeSavedEvent.class).filter(e -> e.sourceKind() == VACANCY_PAY_CHANGE)
                .toList();
    }

    private List<PayrollChangeWithdrawnEvent> withdrawnEvents() {
        return events.stream(PayrollChangeWithdrawnEvent.class).filter(e -> e.sourceKind() == VACANCY_PAY_CHANGE)
                .toList();
    }

    private static Map<UUID, PayChangeVacancyRow> byVacancy(List<PayChangeVacancyRow> rows) {
        return rows.stream().collect(Collectors.toMap(PayChangeVacancyRow::vacancyId, Function.identity()));
    }

    private static <T> T only(List<T> list) {
        assertThat(list).hasSize(1);
        return list.get(0);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    // ================================================================================================== refusals

    private static ApiError.FieldError problem(String field, String message) {
        return new ApiError.FieldError(field, message);
    }

    /** The exception {@code call} ends with (fails when it ends with none, or another type). */
    private static <T extends ApplicationException> T refused(Class<T> type, ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).as("expected %s", type.getSimpleName()).isInstanceOf(type);
        return type.cast(thrown);
    }

    /** A 422 with exactly one problem: its message is the problem's own, on {@code field}. */
    private static void assertOneProblem(ThrowingCallable call, String field, String message) {
        BusinessRuleException refused = refused(BusinessRuleException.class, call);
        assertThat(refused).hasMessage(message);
        assertThat(refused.getStatus().value()).isEqualTo(422);
        assertThat(refused.getFieldErrors()).containsExactly(problem(field, message));
    }

    /** A 400: the command can't be planned at all; the message says what to send, with no field problems. */
    private static void assertCantBePlanned(ThrowingCallable call, String message) {
        ValidationException refused = refused(ValidationException.class, call);
        assertThat(refused).hasMessage(message);
        assertThat(refused.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(refused.getFieldErrors()).isNull();
    }

    // ================================================================================================== the race

    /** What one thread got: its result, or the exception it ended with. */
    private record Attempt(PayChangeResultView result, Throwable failure) {
        boolean succeeded() {
            return failure == null;
        }
    }

    /** Runs both saves at the same moment, each in its own thread, and returns what each got, in the order given. */
    private List<Attempt> race(Supplier<PayChangeResultView> first, Supplier<PayChangeResultView> second)
            throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<PayChangeResultView>> futures = new ArrayList<>();
            for (Supplier<PayChangeResultView> action : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return action.get();
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).as("both threads ready").isTrue();
            go.countDown();
            List<Attempt> attempts = new ArrayList<>();
            for (Future<PayChangeResultView> future : futures) {
                try {
                    attempts.add(new Attempt(future.get(60, TimeUnit.SECONDS), null));
                } catch (ExecutionException e) {
                    attempts.add(new Attempt(null, e.getCause()));
                }
            }
            return attempts;
        } finally {
            pool.shutdownNow();
        }
    }

    // ================================================================================================== clean-up

    /**
     * Deletes every pay terms change the test made, in foreign-key order: its workers to tell, its periods' values,
     * its periods, then the change row. The changes are the ones the test saved, and any other that names, or has a
     * period or a worker row on, one of its vacancies (a race's winner, a change of a failed test).
     */
    private void deletePayTermsChanges() {
        Set<UUID> ids = new LinkedHashSet<>(changeIds);
        for (UUID vacancyId : myVacancyIds) {
            ids.addAll(jdbc.queryForList("SELECT id FROM vacancy_pay_change WHERE vacancy_id = ?", UUID.class,
                    vacancyId));
            ids.addAll(jdbc.queryForList("SELECT vacancy_pay_change_id FROM vacancy_pay_structure "
                    + "WHERE vacancy_id = ? AND vacancy_pay_change_id IS NOT NULL", UUID.class, vacancyId));
            ids.addAll(jdbc.queryForList("SELECT vacancy_pay_change_id FROM vacancy_pay_change_worker "
                    + "WHERE vacancy_id = ?", UUID.class, vacancyId));
        }
        for (UUID id : ids) {
            jdbc.update("DELETE FROM vacancy_pay_change_worker WHERE vacancy_pay_change_id = ?", id);
            jdbc.update("DELETE FROM vacancy_pay_component_value WHERE vacancy_pay_structure_id IN "
                    + "(SELECT id FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ?)", id);
            jdbc.update("DELETE FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ?", id);
            jdbc.update("DELETE FROM vacancy_pay_change WHERE id = ?", id);
        }
    }

    private PayStructureSnapshot payStructureSnapshot() {
        Map<UUID, Map<String, Object>> rows = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM pay_structure ORDER BY id")) {
            rows.put((UUID) row.get("id"), new LinkedHashMap<>(row));
        }
        Map<String, Set<UUID>> ids = new LinkedHashMap<>();
        for (String table : PAY_STRUCTURE_CHILD_TABLES) {
            ids.put(table, new HashSet<>(jdbc.queryForList("SELECT id FROM " + table, UUID.class)));
        }
        return new PayStructureSnapshot(rows, ids);
    }

    /** Deletes every child row added since the snapshot (children first), then puts the structure rows back. */
    private void restorePayStructures(PayStructureSnapshot seeds) {
        for (String table : PAY_STRUCTURE_CHILD_TABLES) {
            List<UUID> added = jdbc.queryForList("SELECT id FROM " + table, UUID.class).stream()
                    .filter(id -> !seeds.childIds().get(table).contains(id))
                    .toList();
            for (UUID id : added) {
                jdbc.update("DELETE FROM " + table + " WHERE id = ?", id);
            }
        }
        for (Map.Entry<UUID, Map<String, Object>> row : seeds.structureRows().entrySet()) {
            List<String> columns = row.getValue().keySet().stream().filter(c -> !c.equals("id")).toList();
            String sql = "UPDATE pay_structure SET "
                    + columns.stream().map(c -> c + " = ?").collect(Collectors.joining(", ")) + " WHERE id = ?";
            Object[] args = Stream.concat(columns.stream().map(row.getValue()::get), Stream.of(row.getKey()))
                    .toArray();
            jdbc.update(sql, args);
        }
    }
}
