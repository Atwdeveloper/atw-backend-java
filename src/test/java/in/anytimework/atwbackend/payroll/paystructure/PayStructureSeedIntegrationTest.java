package in.anytimework.atwbackend.payroll.paystructure;

import in.anytimework.atwbackend.payroll.application.lookup.PayComponentLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentNameHistory;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentBaseItemRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentStatutoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategory;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.DAYS_OF_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.FLAT_AMOUNT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.MULTIPLE_OF_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.PCT_OF_COMPONENTS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.PCT_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BALANCE_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BASIC_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.CANCELLATION_COMPENSATION;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.EARNED_LEAVE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.NIGHT_ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OTHER_EXTRA_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.PIECE_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.SALARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.entry;

/**
 * V69 against the real {@code atw_test} database: the seeded Pay Structures (every field of every row, compared
 * with plan §4.1 / rules §2.1-§2.4), the database CHECKs, the legacy renames, the deleted permission codes and the
 * two new legal limits. It also runs the 1b repository queries once each (compare-and-bump, name history, bulk
 * deletes), so a typo in their JPQL can't wait for the services to find it.
 *
 * <p>How the "bad row" tests stay isolated. A statement PostgreSQL refuses aborts the WHOLE transaction around it,
 * so each attempt runs in its own transaction that is always rolled back ({@link #inRolledBackTransaction}), and
 * builds its own throwaway "sandbox" structure inside it ({@link #createSandbox}). The sandbox's
 * {@code vacancy_type} is a made-up {@code SEED_TEST}, which the database allows (enum columns carry no value
 * CHECK) and which keeps it clear of the unique "one global structure per type" index, so leftovers from other
 * tests (a draft, an extra allowance) can never change the outcome. Nothing it inserts is ever committed. Every bad
 * row also has a valid twin that must be accepted, and each bad row breaks exactly one constraint, whose name the
 * test checks, so a refusal for the wrong reason fails the test.</p>
 *
 * <p>The seeded rows are read through the new entities and repositories (which also proves the JPA mappings match
 * the tables), but the inside flag is checked on the entity, not on {@link ComponentSpec}: the spec forces it by
 * section, which would hide a wrong value in the database.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class PayStructureSeedIntegrationTest {

    private static final LocalDate SEED_DATE = LocalDate.of(2026, 1, 1);
    private static final String SEED_NOTE = "Seeded from the spec (§2.1, §2.3, §3.1)";
    private static final Set<String> EPF_ESIC_GRATUITY = Set.of("EPF", "ESIC", "GRATUITY");
    private static final List<String> DAY_PAY_BASE = List.of("Basic Pay", "House Rent Allowance", "Conveyance Allowance");
    private static final List<String> BONUS_BASE = List.of("Basic Pay", "Week-off Work Pay", "Festival Pay");
    private static final List<ComponentKind> NINE_BUILT_INS = List.of(BASIC_PAY, BALANCE_OF_PAY_RATE, STATUTORY_BONUS,
            EARNED_LEAVE, OVERTIME_PAY, NIGHT_ALLOWANCE, WEEK_OFF_WORK_PAY, FESTIVAL_PAY, CANCELLATION_COMPENSATION);

    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private PayStructureVersionRepository versions;
    @Autowired
    private PayComponentRepository identities;
    @Autowired
    private PayStructureComponentRepository rows;
    @Autowired
    private PayComponentBaseItemRepository baseItems;
    @Autowired
    private PayStructureComponentStatutoryRepository ticks;
    @Autowired
    private PayStructureStatutoryCategoryRepository switches;
    @Autowired
    private PayrollSettingLookup settings;
    @Autowired
    private PayComponentLookupService legacyLookup;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private Clock clock;

    // =============================================================================================================
    // The seeds
    // =============================================================================================================

    @Test
    void fourGlobalStructures_oneActiveStructurePerType_namedByTheTypeLabel() {
        List<PayStructure> global = structures.findGlobalInTypeOrder();

        assertThat(global).extracting(PayStructure::getVacancyType)
                .containsExactly(SALARY, PayStructureType.DAILY, PayStructureType.HOURLY, PIECE_RATE);
        assertThat(global).extracting(PayStructure::getName).containsExactly("Salary", "Daily", "Hourly", "Piece Rate");
        assertThat(global).allSatisfy(s -> {
            assertThat(s.getStatus()).isEqualTo(ActiveStatus.ACTIVE);
            assertThat(s.getCompanyId()).isNull();
            assertThat(s.getVacancyId()).isNull();
        });
    }

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void version1_isActiveFromTheFirstOfJanuary_activatedBySystem_withTheSeedNote(PayStructureType type) {
        PayStructureVersion v1 = loadVersion1(type).version();

        assertThat(v1.getState()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(v1.getEffectiveFrom()).isEqualTo(SEED_DATE);
        assertThat(v1.getActivatedAt()).isNotNull();
        assertThat(v1.getActivatedBy()).as("NULL is shown as System").isNull();
        assertThat(v1.getNote()).isEqualTo(SEED_NOTE);
        assertThat(v1.getCreatedBy()).isEqualTo("system");
    }

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void builtInIdentities_oneOfEachKind_pieceRateHasNoOvertimeAtAll(PayStructureType type) {
        Loaded v1 = loadVersion1(type);
        List<PayComponent> all = identities.findByPayStructureId(v1.structure().getId());
        List<ComponentKind> expectedBuiltIns = type == PIECE_RATE
                ? NINE_BUILT_INS.stream().filter(k -> k != OVERTIME_PAY).toList()
                : NINE_BUILT_INS;

        List<ComponentKind> builtIns = all.stream().filter(PayComponent::isBuiltIn).map(PayComponent::getKind).toList();
        assertThat(builtIns).hasSize(type == PIECE_RATE ? 8 : 9).containsExactlyInAnyOrderElementsOf(expectedBuiltIns);
        if (type == PIECE_RATE) {
            assertThat(all).extracting(PayComponent::getKind).doesNotContain(OVERTIME_PAY);
        }
        assertThat(all).allSatisfy(identity -> {
            assertThat(identity.getSection()).isEqualTo(identity.getKind().section());
            assertThat(identity.isBuiltIn()).isEqualTo(identity.getKind().builtIn());
        });

        // House Rent Allowance is the one seeded plain component: an ALLOWANCE identity, not a built-in.
        UUID hraIdentityId = v1.rows().stream().filter(r -> r.getName().equals("House Rent Allowance"))
                .findFirst().orElseThrow().getPayComponentId();
        PayComponent hra = all.stream().filter(i -> i.getId().equals(hraIdentityId)).findFirst().orElseThrow();
        assertThat(hra.getKind()).isEqualTo(ALLOWANCE);
        assertThat(hra.isBuiltIn()).isFalse();

        // Every version-1 row points at an identity of its own structure, with the same section and kind.
        Map<UUID, PayComponent> byId = all.stream().collect(Collectors.toMap(PayComponent::getId, i -> i));
        assertThat(v1.rows()).allSatisfy(row -> {
            PayComponent identity = byId.get(row.getPayComponentId());
            assertThat(identity).isNotNull();
            assertThat(row.getKind()).isEqualTo(identity.getKind());
            assertThat(row.getSection()).isEqualTo(identity.getSection());
        });
    }

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void version1Rows_matchTheSeedTable_fieldByField(PayStructureType type) {
        Loaded v1 = loadVersion1(type);
        Map<UUID, String> categoryCodes = categoryCodesById();
        List<Expected> expected = expectedRows(type);
        List<ComponentSpec> inOrder = v1.spec().calculationOrder();
        Map<UUID, PayStructureComponent> rowByIdentity = v1.rows().stream()
                .collect(Collectors.toMap(PayStructureComponent::getPayComponentId, r -> r));

        assertThat(inOrder).extracting(ComponentSpec::name)
                .containsExactlyElementsOf(expected.stream().map(Expected::name).toList());
        SoftAssertions.assertSoftly(softly -> {
            for (int i = 0; i < expected.size(); i++) {
                Expected e = expected.get(i);
                ComponentSpec spec = inOrder.get(i);
                PayStructureComponent row = rowByIdentity.get(spec.componentId());
                String at = type + " / " + e.name() + ": ";
                softly.assertThat(row.getKind()).as(at + "kind").isEqualTo(e.kind());
                softly.assertThat(row.getSection()).as(at + "section").isEqualTo(e.kind().section());
                softly.assertThat(row.getPayslipName()).as(at + "payslip name").isEqualTo(e.payslipName());
                softly.assertThat(row.isActive()).as(at + "active").isTrue();
                softly.assertThat(row.getDisplayOrder()).as(at + "display order").isEqualTo(e.displayOrder());
                softly.assertThat(row.getCalculationMethod()).as(at + "method").isEqualTo(e.method());
                assertDecimal(softly, row.getValue(), e.value(), at + "value");
                softly.assertThat(row.isInsidePayRate()).as(at + "inside (as stored)").isEqualTo(e.inside());
                assertDecimal(softly, row.getCompanyMin(), e.companyMin(), at + "company min");
                assertDecimal(softly, row.getCompanyMax(), e.companyMax(), at + "company max");
                softly.assertThat(row.isCountsAsWages()).as(at + "counts as wages").isEqualTo(e.countsAsWages());
                softly.assertThat(row.isApplyBonusCeiling()).as(at + "ceiling").isFalse();
                softly.assertThat(row.getPaidWhen()).as(at + "paid when").isNull();
                softly.assertThat(row.getStartsAfterHoursDefault()).as(at + "starts after default")
                        .isEqualTo(e.startsAfter() == null ? null : e.startsAfter().defaultHours());
                softly.assertThat(row.getStartsAfterHoursMin()).as(at + "starts after min")
                        .isEqualTo(e.startsAfter() == null ? null : e.startsAfter().minHours());
                softly.assertThat(row.getStartsAfterHoursMax()).as(at + "starts after max")
                        .isEqualTo(e.startsAfter() == null ? null : e.startsAfter().maxHours());

                // Bases are stored by identity; list their names in calculation order, as the screens do.
                List<String> baseNames = inOrder.stream()
                        .filter(c -> spec.baseComponentIds().contains(c.componentId()))
                        .map(ComponentSpec::name)
                        .toList();
                softly.assertThat(baseNames).as(at + "base").isEqualTo(e.base());
                softly.assertThat(spec.baseComponentIds()).as(at + "base ids all in this version").hasSize(e.base().size());
                Set<String> tickCodes = spec.statutoryCategoryIds().stream().map(categoryCodes::get).collect(Collectors.toSet());
                softly.assertThat(tickCodes).as(at + "statutory ticks").isEqualTo(e.ticks());
            }
        });
    }

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void version1SwitchRow_turnsOnEpfEsicAndGratuity(PayStructureType type) {
        PayStructureSpec spec = loadVersion1(type).spec();
        Map<UUID, String> codes = categoryCodesById();

        Map<String, Boolean> byCode = new HashMap<>();
        spec.categorySwitches().forEach((id, on) -> byCode.put(codes.get(id), on));

        assertThat(byCode).containsOnly(entry("EPF", true), entry("ESIC", true), entry("GRATUITY", true));
        assertThat(spec.switchedOn(categoryId("EPF"))).isTrue();
    }

    // =============================================================================================================
    // The old design: renamed tables, deleted permissions and API; the two new legal limits
    // =============================================================================================================

    @Test
    void oldPayComponentTables_areRenamedLegacy_withTheirConstraintsAndIndex_andKeepTheirRows() {
        assertThat(relationExists("legacy_pay_component")).isTrue();
        assertThat(relationExists("legacy_pay_component_statutory_mapping")).isTrue();
        assertThat(relationExists("pay_component_statutory_mapping")).isFalse();
        // pay_component is now the new identity table, not the old catalog.
        assertThat(columns("pay_component")).contains("pay_structure_id", "component_kind", "built_in").doesNotContain("code");
        assertThat(columns("legacy_pay_component")).contains("code", "name", "display_order", "status");

        assertThat(constraints("legacy_pay_component")).containsKeys("legacy_pay_component_pkey", "uq_legacy_pay_component_code");
        Map<String, String> mapping = constraints("legacy_pay_component_statutory_mapping");
        assertThat(mapping).containsKeys("legacy_pay_component_statutory_mapping_pkey",
                "legacy_pay_component_statutory_mapping_pay_component_id_fkey");
        assertThat(mapping.get("legacy_pay_component_statutory_mapping_pay_component_id_fkey"))
                .contains("REFERENCES legacy_pay_component(id)");
        assertThat(constraints("pay_component")).containsKey("pay_component_pkey");
        assertThat(indexes("legacy_pay_component_statutory_mapping"))
                .contains("uq_legacy_pay_comp_stat_map_component_head_effective_active");

        List<String> oldNames = jdbc.queryForList("SELECT conname FROM pg_constraint WHERE conname IN "
                + "('uq_pay_component_code', 'pay_component_statutory_mapping_pkey', "
                + "'pay_component_statutory_mapping_pay_component_id_fkey')", String.class);
        assertThat(oldNames).isEmpty();
        assertThat(relationExists("uq_pay_comp_statutory_mapping_component_head_effective_active")).isFalse();

        assertThat(jdbc.queryForList("SELECT code FROM legacy_pay_component", String.class))
                .contains("BONUS", "EL", "NIGHT_ALLOWANCE", "HRA", "CONVEYANCE", "OVERTIME");
    }

    @Test
    void oldLookup_stillReadsTheRenamedTables_throughItsNativeQuery() {
        assertThat(legacyLookup.wageBaseExcludedComponentCodes(SEED_DATE))
                .containsExactlyInAnyOrder("BONUS", "EL", "HRA", "CONVEYANCE", "OVERTIME");
    }

    @Test
    void oldPermissionCodes_areGone_andTheOldControllerClassIsDeleted() {
        Integer left = jdbc.queryForObject("SELECT count(*) FROM admin_permission WHERE code IN ("
                + "'pay_component.view', 'pay_component.create', 'pay_component.toggle_status', "
                + "'pay_component_statutory_mapping.view', 'pay_component_statutory_mapping.create', "
                + "'pay_component_statutory_mapping.toggle_status')", Integer.class);
        assertThat(left).isZero();
        Integer kept = jdbc.queryForObject("SELECT count(*) FROM admin_permission WHERE code = 'payroll.setup_view'",
                Integer.class);
        assertThat(kept).as("payroll.setup_view stays (V70 later deleted payroll_rate.view and payroll_setting.view)")
                .isEqualTo(1);

        assertThatThrownBy(() -> Class.forName("in.anytimework.atwbackend.payroll.api.admin.AdminPayComponentController"))
                .isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void newLegalLimits_readBackAsTwoAndOneQuarter_forTheSeedDateAndForToday() {
        LocalDate today = LocalDate.now(clock);
        for (LocalDate date : List.of(SEED_DATE, today)) {
            assertThat(settings.getNumber(PayrollSettingKey.STATUTORY_MIN_OVERTIME_MULTIPLIER, date))
                    .as("overtime legal minimum on " + date).isEqualByComparingTo("2");
            assertThat(settings.getNumber(PayrollSettingKey.STATUTORY_MIN_EL_DAYS_SALARY, date))
                    .as("Salary EL floor on " + date).isEqualByComparingTo("1.25");
        }
    }

    // =============================================================================================================
    // The CHECKs and keys refuse bad rows (each in its own rolled-back transaction, see the class Javadoc)
    // =============================================================================================================

    static Stream<Arguments> badComponentRows() {
        return Stream.of(
                Arguments.of("a Pay Rate Breakup row with company limits", BASIC_PAY,
                        change("company_min", dec("50"), "company_max", dec("50")),
                        "chk_pay_structure_component_limits_presence"),
                Arguments.of("a Pay Rate Breakup row outside the pay rate", BASIC_PAY,
                        change("inside_pay_rate", false), "chk_pay_structure_component_breakup_inside"),
                Arguments.of("a method and value on the Balance of Pay Rate", BALANCE_OF_PAY_RATE,
                        change("calculation_method", "PCT_OF_PAY_RATE", "value", dec("10")),
                        "chk_pay_structure_component_method_presence"),
                Arguments.of("an Extra Pay row inside the pay rate", OTHER_EXTRA_PAY,
                        change("inside_pay_rate", true), "chk_pay_structure_component_extra_on_top"),
                Arguments.of("the government-ceiling tick on Earned Leave", EARNED_LEAVE,
                        change("apply_bonus_ceiling", true), "chk_pay_structure_component_ceiling_bonus_only"),
                Arguments.of("starts-after hours on Night Allowance", NIGHT_ALLOWANCE,
                        change("starts_after_hours_default", 1, "starts_after_hours_min", 0, "starts_after_hours_max", 4),
                        "chk_pay_structure_component_starts_after_overtime_only"),
                Arguments.of("Overtime Pay without starts-after hours", OVERTIME_PAY,
                        change("starts_after_hours_default", null, "starts_after_hours_min", null,
                                "starts_after_hours_max", null),
                        "chk_pay_structure_component_starts_after_overtime_only"),
                Arguments.of("a starts-after upper limit above 24 hours", OVERTIME_PAY,
                        change("starts_after_hours_max", 25), "chk_pay_structure_component_starts_after_range"),
                Arguments.of("a company lower limit above the value", FESTIVAL_PAY,
                        change("company_min", dec("2.5")), "chk_pay_structure_component_limits_order"),
                Arguments.of("\"Paid when\" on a built-in Extra Pay", NIGHT_ALLOWANCE,
                        change("paid_when", "NIGHT_SHIFT"), "chk_pay_structure_component_paid_when"),
                Arguments.of("Cancellation Compensation counted as wages", CANCELLATION_COMPENSATION,
                        change("counts_as_wages", true), "chk_pay_structure_component_cancellation_not_wages"),
                Arguments.of("a blank payslip name", BASIC_PAY,
                        change("payslip_name", "   "), "chk_pay_structure_component_payslip_name_not_blank"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badComponentRows")
    void badComponentRow_isRefusedByItsOwnConstraint_whileItsValidTwinIsAccepted(
            String description, ComponentKind kind, Map<String, Object> change, String constraint) {
        assertThatCode(() -> inSandbox(true, sandbox -> insertRow(sandbox, kind, Map.of())))
                .as("the valid twin of " + description).doesNotThrowAnyException();

        Throwable thrown = catchThrowable(() -> inSandbox(true, sandbox -> insertRow(sandbox, kind, change)));

        assertThat(thrown).as(description).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(violatedConstraint(thrown)).as(description).isEqualTo(constraint);
    }

    @Test
    void aSecondDraft_isRefused_butAnActiveVersionNextToTheDraftIsAccepted() {
        assertThatCode(() -> inSandbox(true, sandbox -> insertVersion(sandbox.structureId(), 2, "ACTIVE", SEED_DATE)))
                .doesNotThrowAnyException();

        Throwable thrown = catchThrowable(() -> inSandbox(true, sandbox ->
                insertVersion(sandbox.structureId(), 2, "DRAFT", null)));

        assertThat(thrown).isInstanceOf(DuplicateKeyException.class);
        assertThat(violatedConstraint(thrown)).isEqualTo("uq_pay_structure_version_one_draft");
    }

    @Test
    void aDraftWithAnEffectiveDate_andAnActiveVersionWithoutOne_areRefused() {
        assertThatCode(() -> inSandbox(false, sandbox -> insertVersion(sandbox.structureId(), 1, "DRAFT", null)))
                .doesNotThrowAnyException();

        Throwable datedDraft = catchThrowable(() -> inSandbox(false, sandbox -> insertVersion(sandbox.structureId(), 1,
                "DRAFT", SEED_DATE)));
        assertThat(violatedConstraint(datedDraft)).isEqualTo("chk_pay_structure_version_draft_fields");

        Throwable undatedActive = catchThrowable(() -> inSandbox(false, sandbox -> insertVersion(sandbox.structureId(),
                1, "ACTIVE", null)));
        assertThat(violatedConstraint(undatedActive)).isEqualTo("chk_pay_structure_version_active_fields");
    }

    @Test
    void aSecondBuiltInIdentityOfTheSameKind_isRefused_butASecondPlainOneIsAccepted() {
        assertThatCode(() -> inSandbox(false, sandbox -> insertIdentity(sandbox.structureId(), ALLOWANCE)))
                .doesNotThrowAnyException();

        Throwable thrown = catchThrowable(() -> inSandbox(false, sandbox -> insertIdentity(sandbox.structureId(), BASIC_PAY)));

        assertThat(thrown).isInstanceOf(DuplicateKeyException.class);
        assertThat(violatedConstraint(thrown)).isEqualTo("uq_pay_component_structure_built_in_kind");
    }

    @Test
    void anIdentityInTheWrongSection_orWithTheWrongBuiltInFlag_isRefused() {
        Throwable wrongSection = catchThrowable(() -> inSandbox(false, sandbox -> insert("pay_component",
                values("id", UUID.randomUUID(), "pay_structure_id", sandbox.structureId(), "section", "BENEFITS",
                        "component_kind", "ALLOWANCE", "built_in", false))));
        assertThat(violatedConstraint(wrongSection)).isEqualTo("chk_pay_component_kind_section");

        Throwable wrongFlag = catchThrowable(() -> inSandbox(false, sandbox -> insert("pay_component",
                values("id", UUID.randomUUID(), "pay_structure_id", sandbox.structureId(), "section", "PAY_RATE_BREAKUP",
                        "component_kind", "ALLOWANCE", "built_in", true))));
        assertThat(violatedConstraint(wrongFlag)).isEqualTo("chk_pay_component_built_in");
    }

    @Test
    void aVersionRowClaimingAnotherKindThanItsIdentity_isRefusedByTheCompositeForeignKey() {
        // A valid Allowance row in every column, but pointing at the Basic Pay identity.
        Throwable thrown = catchThrowable(() -> inSandbox(true, sandbox -> insertRow(sandbox, ALLOWANCE,
                change("pay_component_id", sandbox.identity().get(BASIC_PAY)))));

        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(violatedConstraint(thrown)).isEqualTo("fk_pay_structure_component_identity");
    }

    // =============================================================================================================
    // The 1b repository queries, run once each
    // =============================================================================================================

    @Test
    void bumpRevision_movesTheRevisionOnce_andRefusesTheSameExpectedRevisionAgain() {
        UUID dailyId = structures.findByVacancyTypeAndCompanyIdIsNullAndVacancyIdIsNull(PayStructureType.DAILY)
                .orElseThrow().getId();

        inRolledBackTransaction(() -> {
            long revision = structures.findByIdForUpdate(dailyId).orElseThrow().revision();
            Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);

            assertThat(structures.bumpRevision(dailyId, revision, now, "seed-test")).isEqualTo(1);
            assertThat(structures.bumpRevision(dailyId, revision, now, "seed-test"))
                    .as("the same expected revision a second time is stale").isZero();

            Map<String, Object> row = jdbc.queryForMap("SELECT version, updated_by FROM pay_structure WHERE id = ?", dailyId);
            assertThat(((Number) row.get("version")).longValue()).isEqualTo(revision + 1);
            assertThat(row.get("updated_by")).isEqualTo("seed-test");
            assertThat(jdbc.queryForObject("SELECT updated_at FROM pay_structure WHERE id = ?", OffsetDateTime.class, dailyId)
                    .toInstant()).isEqualTo(now);
            assertThat(structures.findById(dailyId).orElseThrow().revision()).isEqualTo(revision + 1);
        });
    }

    @Test
    void nameHistoryAndVersionQueries_readTheSeededVersion() {
        Loaded v1 = loadVersion1(PayStructureType.DAILY);
        UUID structureId = v1.structure().getId();
        UUID basicId = v1.spec().builtIn(BASIC_PAY).orElseThrow().componentId();

        List<ComponentNameHistory> history = rows.findActiveNameHistory(structureId);
        assertThat(history).filteredOn(h -> h.versionNo() == 1).extracting(ComponentNameHistory::name)
                .containsExactlyInAnyOrder("Basic Pay", "House Rent Allowance", "Conveyance Allowance", "Bonus",
                        "Earned Leave", "Overtime Pay", "Night Allowance", "Week-off Work Pay", "Festival Pay",
                        "Cancellation Compensation");
        assertThat(history).contains(new ComponentNameHistory(basicId, 1, "Basic Pay"));

        assertThat(identities.existsInActiveVersion(basicId)).isTrue();
        assertThat(versions.maxVersionNo(structureId)).isGreaterThanOrEqualTo(1);
        assertThat(versions.findByIdAndPayStructureId(v1.version().getId(), structureId)).isPresent();
        assertThat(versions.findByIdAndPayStructureId(v1.version().getId(), UUID.randomUUID())).isEmpty();
        assertThat(versions.findByPayStructureIdOrderByVersionNoDesc(structureId)).last()
                .extracting(PayStructureVersion::getVersionNo).isEqualTo(1);
        assertThat(rows.findByPayStructureVersionIdAndPayComponentId(v1.version().getId(), basicId))
                .get().extracting(PayStructureComponent::getName).isEqualTo("Basic Pay");
    }

    @Test
    void bulkDeletes_removeADraftChildFirst_andTheOrphanDeleteKeepsIdentitiesStillUsed() {
        inSandbox(true, sandbox -> {
            UUID draft = sandbox.draftId();
            UUID epf = categoryId("EPF");
            UUID basicRow = insertRow(sandbox, BASIC_PAY, Map.of());
            UUID hraRow = insertRow(sandbox, ALLOWANCE, Map.of());
            UUID siteRow = insertRow(sandbox, OTHER_EXTRA_PAY, Map.of());
            insert("pay_component_base_item", values("id", UUID.randomUUID(), "pay_structure_component_id", hraRow,
                    "base_pay_component_id", sandbox.identity().get(BASIC_PAY)));
            insert("pay_component_base_item", values("id", UUID.randomUUID(), "pay_structure_component_id", siteRow,
                    "base_pay_component_id", sandbox.identity().get(ALLOWANCE)));
            insert("pay_structure_component_statutory", values("id", UUID.randomUUID(),
                    "pay_structure_component_id", basicRow, "statutory_category_id", epf));
            insert("pay_structure_statutory_category", values("id", UUID.randomUUID(),
                    "pay_structure_version_id", draft, "statutory_category_id", epf, "enabled", true));

            // The four queries that load a version.
            assertThat(rows.findByPayStructureVersionId(draft)).hasSize(3);
            assertThat(baseItems.findByPayStructureComponentIdIn(List.of(basicRow, hraRow, siteRow))).hasSize(2);
            assertThat(ticks.findByPayStructureComponentIdIn(List.of(basicRow, hraRow, siteRow))).singleElement()
                    .satisfies(t -> assertThat(t.getStatutoryCategoryId()).isEqualTo(epf));
            assertThat(switches.findByPayStructureVersionId(draft)).singleElement()
                    .satisfies(s -> assertThat(s.isEnabled()).isTrue())
                    .extracting(PayStructureStatutoryCategory::getStatutoryCategoryId).isEqualTo(epf);
            assertThat(baseItems.findByBasePayComponentId(sandbox.identity().get(BASIC_PAY))).hasSize(1);
            assertThat(identities.existsInActiveVersion(sandbox.identity().get(BASIC_PAY)))
                    .as("only in a draft").isFalse();

            // Row-level deletes (a component Save replaces its own ticks and base items).
            assertThat(baseItems.deleteByComponentRowId(siteRow)).isEqualTo(1);
            assertThat(ticks.deleteByComponentRowId(basicRow)).isEqualTo(1);
            jdbc.update("DELETE FROM pay_structure_component WHERE id = ?", basicRow);

            // Basic Pay now has no row, but House Rent Allowance's base still names it, so it is kept;
            // 12 identities - House Rent Allowance and Site (rows) - Basic Pay (named by a base item) = 9 orphans.
            assertThat(identities.deleteOrphans(sandbox.structureId())).isEqualTo(9);
            assertThat(identities.findByPayStructureId(sandbox.structureId())).extracting(PayComponent::getKind)
                    .containsExactlyInAnyOrder(BASIC_PAY, ALLOWANCE, OTHER_EXTRA_PAY);

            // Discard, child first: base items, ticks, switch row, rows, then the identities left without rows.
            assertThat(baseItems.deleteByVersionId(draft)).isEqualTo(1);
            assertThat(ticks.deleteByVersionId(draft)).isZero();
            assertThat(switches.deleteByVersionId(draft)).isEqualTo(1);
            assertThat(rows.deleteByVersionId(draft)).isEqualTo(2);
            assertThat(identities.deleteOrphans(sandbox.structureId())).isEqualTo(3);
            assertThat(identities.findByPayStructureId(sandbox.structureId())).isEmpty();
        });
    }

    // =============================================================================================================
    // Expected seed (plan §4.1 "Starting data", rules §2.1-§2.2)
    // =============================================================================================================

    private record Expected(ComponentKind kind, String name, String payslipName, int displayOrder,
                            CalculationMethod method, String value, boolean inside, String companyMin,
                            String companyMax, boolean countsAsWages, StartsAfter startsAfter, List<String> base,
                            Set<String> ticks) {
    }

    /** Every version-1 row of a type, in calculation order: Breakup, Benefits, Extra Pay. */
    private static List<Expected> expectedRows(PayStructureType type) {
        boolean salary = type == SALARY;
        boolean overtime = type != PIECE_RATE;
        int shift = overtime ? 1 : 0; // Overtime Pay takes Extra Pay order 1 where it exists
        List<Expected> expected = new ArrayList<>();
        expected.add(new Expected(BASIC_PAY, "Basic Pay", "Basic", 1, PCT_OF_PAY_RATE, "50", true, null, null, true,
                null, List.of(), EPF_ESIC_GRATUITY));
        expected.add(new Expected(ALLOWANCE, "House Rent Allowance", "HRA", 2, PCT_OF_COMPONENTS, "50", true, null,
                null, false, null, List.of("Basic Pay"), Set.of()));
        expected.add(new Expected(BALANCE_OF_PAY_RATE, "Conveyance Allowance", "Conveyance", 3, null, null, true, null,
                null, false, null, List.of(), Set.of()));
        if (salary) {
            expected.add(new Expected(STATUTORY_BONUS, "Bonus", "Bonus", 1, PCT_OF_COMPONENTS, "8.33", false, "8.33",
                    "20", false, null, BONUS_BASE, Set.of()));
            expected.add(new Expected(EARNED_LEAVE, "Earned Leave", "EL", 2, DAYS_OF_PAY, "1.25", false, "1.25", "3",
                    false, null, List.of(), Set.of()));
        } else {
            expected.add(new Expected(STATUTORY_BONUS, "Bonus", "Advance bonus", 1, PCT_OF_COMPONENTS, "8.33", true,
                    "8.33", "8.33", false, null, BONUS_BASE, Set.of()));
            expected.add(new Expected(EARNED_LEAVE, "Earned Leave", "EL", 2, PCT_OF_COMPONENTS, "5", true, "5", "5",
                    false, null, List.of("Basic Pay"), Set.of()));
        }
        if (overtime) {
            expected.add(new Expected(OVERTIME_PAY, "Overtime Pay", "Overtime", 1, MULTIPLE_OF_RATE, "2", false, "1", "3",
                    false, new StartsAfter(1, 0, 4), List.of("Basic Pay"), Set.of()));
        }
        expected.add(new Expected(NIGHT_ALLOWANCE, "Night Allowance", "Night allowance", 1 + shift, FLAT_AMOUNT, "0",
                false, "0", "0", false, null, List.of(), Set.of()));
        expected.add(new Expected(WEEK_OFF_WORK_PAY, "Week-off Work Pay", "Week-off work", 2 + shift, MULTIPLE_OF_RATE,
                "1", false, "1", "1", true, null, DAY_PAY_BASE, EPF_ESIC_GRATUITY));
        expected.add(new Expected(FESTIVAL_PAY, "Festival Pay", "Festival pay", 3 + shift, MULTIPLE_OF_RATE, "2", false,
                "1", "3", true, null, DAY_PAY_BASE, EPF_ESIC_GRATUITY));
        expected.add(new Expected(CANCELLATION_COMPENSATION, "Cancellation Compensation", "Cancellation compensation",
                4 + shift, null, null, false, null, null, false, null, List.of(), Set.of()));
        return expected;
    }

    private static void assertDecimal(SoftAssertions softly, BigDecimal actual, String expected, String description) {
        if (expected == null) {
            softly.assertThat(actual).as(description).isNull();
        } else {
            softly.assertThat(actual).as(description).isEqualByComparingTo(expected);
        }
    }

    // =============================================================================================================
    // Loading the seeded version 1 through the new repositories
    // =============================================================================================================

    private record Loaded(PayStructure structure, PayStructureVersion version, List<PayStructureComponent> rows,
                          PayStructureSpec spec) {
    }

    private Loaded loadVersion1(PayStructureType type) {
        PayStructure structure = structures.findByVacancyTypeAndCompanyIdIsNullAndVacancyIdIsNull(type).orElseThrow();
        PayStructureVersion v1 = versions.findActiveVersions(structure.getId()).stream()
                .filter(v -> v.getVersionNo() == 1).findFirst().orElseThrow();
        List<PayStructureComponent> versionRows = rows.findByPayStructureVersionId(v1.getId());
        List<UUID> rowIds = versionRows.stream().map(PayStructureComponent::getId).toList();

        Map<UUID, Set<UUID>> basesByRow = new HashMap<>();
        baseItems.findByPayStructureComponentIdIn(rowIds).forEach(b -> basesByRow
                .computeIfAbsent(b.getPayStructureComponentId(), k -> new HashSet<>()).add(b.getBasePayComponentId()));
        Map<UUID, Set<UUID>> ticksByRow = new HashMap<>();
        ticks.findByPayStructureComponentIdIn(rowIds).forEach(t -> ticksByRow
                .computeIfAbsent(t.getPayStructureComponentId(), k -> new HashSet<>()).add(t.getStatutoryCategoryId()));
        Map<UUID, Boolean> switchRow = new HashMap<>();
        switches.findByPayStructureVersionId(v1.getId())
                .forEach(s -> switchRow.put(s.getStatutoryCategoryId(), s.isEnabled()));

        List<ComponentSpec> components = versionRows.stream()
                .map(r -> r.toSpec(basesByRow.getOrDefault(r.getId(), Set.of()), ticksByRow.getOrDefault(r.getId(), Set.of())))
                .toList();
        return new Loaded(structure, v1, versionRows, new PayStructureSpec(type, components, switchRow));
    }

    private Map<UUID, String> categoryCodesById() {
        Map<UUID, String> codes = new HashMap<>();
        jdbc.query("SELECT id, code FROM statutory_category", rs -> {
            codes.put(rs.getObject("id", UUID.class), rs.getString("code"));
        });
        return codes;
    }

    private UUID categoryId(String code) {
        return jdbc.queryForObject("SELECT id FROM statutory_category WHERE code = ?", UUID.class, code);
    }

    // =============================================================================================================
    // Catalog helpers
    // =============================================================================================================

    private boolean relationExists(String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass(?::text) IS NOT NULL", Boolean.class,
                "public." + name));
    }

    private List<String> columns(String table) {
        return jdbc.queryForList("SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = ?", String.class, table);
    }

    /** Name → definition of the table's constraints, without PostgreSQL 18's automatic NOT NULL ones. */
    private Map<String, String> constraints(String table) {
        Map<String, String> found = new LinkedHashMap<>();
        jdbc.query("SELECT conname, pg_get_constraintdef(oid) AS def FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND contype <> 'n'", rs -> {
            found.put(rs.getString("conname"), rs.getString("def"));
        }, table);
        return found;
    }

    private List<String> indexes(String table) {
        return jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = ?",
                String.class, table);
    }

    // =============================================================================================================
    // The sandbox: a throwaway structure inside a transaction that is always rolled back
    // =============================================================================================================

    /** A throwaway structure with one identity of every kind (12) and, optionally, an empty draft. */
    private record Sandbox(UUID structureId, UUID draftId, Map<ComponentKind, UUID> identity) {
    }

    private void inSandbox(boolean withDraft, Consumer<Sandbox> work) {
        inRolledBackTransaction(() -> work.accept(createSandbox(withDraft)));
    }

    /** Runs {@code work} in a new transaction that is rolled back at the end, whether it fails or not. */
    private void inRolledBackTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
        });
    }

    private Sandbox createSandbox(boolean withDraft) {
        UUID structureId = UUID.randomUUID();
        insert("pay_structure", values("id", structureId, "vacancy_type", "SEED_TEST", "name", "Seed test sandbox"));
        Map<ComponentKind, UUID> identity = new EnumMap<>(ComponentKind.class);
        for (ComponentKind kind : ComponentKind.values()) {
            identity.put(kind, insertIdentity(structureId, kind));
        }
        UUID draftId = null;
        if (withDraft) {
            draftId = insertVersion(structureId, 1, "DRAFT", null);
        }
        return new Sandbox(structureId, draftId, identity);
    }

    private UUID insertIdentity(UUID structureId, ComponentKind kind) {
        UUID id = UUID.randomUUID();
        insert("pay_component", values("id", id, "pay_structure_id", structureId, "section", kind.section().name(),
                "component_kind", kind.name(), "built_in", kind.builtIn()));
        return id;
    }

    /** An ACTIVE version gets its date and activation time; a DRAFT gets the date only if one is passed. */
    private UUID insertVersion(UUID structureId, int versionNo, String state, LocalDate effectiveFrom) {
        UUID id = UUID.randomUUID();
        OffsetDateTime activatedAt = state.equals("ACTIVE") && effectiveFrom != null ? OffsetDateTime.now(clock) : null;
        insert("pay_structure_version", values("id", id, "pay_structure_id", structureId, "version_no", versionNo,
                "state", state, "effective_from", effectiveFrom, "activated_at", activatedAt));
        return id;
    }

    /** Inserts the valid template row of {@code kind} into the sandbox draft, with {@code change} applied on top. */
    private UUID insertRow(Sandbox sandbox, ComponentKind kind, Map<String, Object> change) {
        UUID id = UUID.randomUUID();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("pay_structure_version_id", sandbox.draftId());
        row.put("pay_component_id", sandbox.identity().get(kind));
        row.putAll(validRow(kind));
        row.putAll(change);
        insert("pay_structure_component", row);
        return id;
    }

    /** A row of {@code kind} that every CHECK accepts (the seed's values, or a plain example for plain kinds). */
    private static Map<String, Object> validRow(ComponentKind kind) {
        Map<String, Object> row = values("section", kind.section().name(), "component_kind", kind.name(),
                "name", kind.label(), "payslip_name", kind.label(), "active", true, "display_order", 1,
                "counts_as_wages", false);
        switch (kind) {
            case BASIC_PAY -> row.putAll(values("calculation_method", "PCT_OF_PAY_RATE", "value", dec("50"),
                    "inside_pay_rate", true, "counts_as_wages", true));
            case BALANCE_OF_PAY_RATE -> row.put("inside_pay_rate", true);
            case ALLOWANCE -> row.putAll(values("calculation_method", "PCT_OF_COMPONENTS", "value", dec("50"),
                    "inside_pay_rate", true));
            case STATUTORY_BONUS -> row.putAll(values("calculation_method", "PCT_OF_COMPONENTS", "value", dec("8.33"),
                    "inside_pay_rate", true, "company_min", dec("8.33"), "company_max", dec("8.33")));
            case EARNED_LEAVE -> row.putAll(values("calculation_method", "PCT_OF_COMPONENTS", "value", dec("5"),
                    "inside_pay_rate", true, "company_min", dec("5"), "company_max", dec("5")));
            case OTHER_BENEFIT -> row.putAll(values("calculation_method", "FLAT_AMOUNT", "value", dec("10"),
                    "inside_pay_rate", false, "company_min", dec("0"), "company_max", dec("20")));
            case OVERTIME_PAY -> row.putAll(values("calculation_method", "MULTIPLE_OF_RATE", "value", dec("2"),
                    "inside_pay_rate", false, "company_min", dec("1"), "company_max", dec("3"),
                    "starts_after_hours_default", 1, "starts_after_hours_min", 0, "starts_after_hours_max", 4));
            case NIGHT_ALLOWANCE -> row.putAll(values("calculation_method", "FLAT_AMOUNT", "value", dec("0"),
                    "inside_pay_rate", false, "company_min", dec("0"), "company_max", dec("0")));
            case WEEK_OFF_WORK_PAY -> row.putAll(values("calculation_method", "MULTIPLE_OF_RATE", "value", dec("1"),
                    "inside_pay_rate", false, "company_min", dec("1"), "company_max", dec("1"), "counts_as_wages", true));
            case FESTIVAL_PAY -> row.putAll(values("calculation_method", "MULTIPLE_OF_RATE", "value", dec("2"),
                    "inside_pay_rate", false, "company_min", dec("1"), "company_max", dec("3"), "counts_as_wages", true));
            case CANCELLATION_COMPENSATION -> row.put("inside_pay_rate", false);
            case OTHER_EXTRA_PAY -> row.putAll(values("calculation_method", "PCT_OF_COMPONENTS", "value", dec("10"),
                    "inside_pay_rate", false, "company_min", dec("0"), "company_max", dec("20"),
                    "paid_when", "EVERY_SHIFT"));
        }
        return row;
    }

    /** INSERT of the non-null values only, so a {@code null} in {@code columns} means "leave it NULL". */
    private void insert(String table, Map<String, Object> columns) {
        Map<String, Object> present = new LinkedHashMap<>();
        columns.forEach((column, value) -> {
            if (value != null) {
                present.put(column, value);
            }
        });
        String sql = "INSERT INTO " + table + " (" + String.join(", ", present.keySet()) + ") VALUES ("
                + present.keySet().stream().map(column -> "?").collect(Collectors.joining(", ")) + ")";
        jdbc.update(sql, present.values().toArray());
    }

    /** The constraint PostgreSQL named in the error (unique index names count as constraints here). */
    private static String violatedConstraint(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
                return psql.getServerErrorMessage().getConstraint();
            }
        }
        throw new AssertionError("Expected a PostgreSQL error, got: " + thrown);
    }

    /** Column → value pairs in order; values may be {@code null} (Map.of can't hold null). */
    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static Map<String, Object> change(Object... pairs) {
        return values(pairs);
    }

    private static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }
}
