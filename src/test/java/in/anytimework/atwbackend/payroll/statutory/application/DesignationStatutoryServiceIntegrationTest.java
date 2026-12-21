package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutoryLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutorySwitches;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.statutory.domain.DesignationStatutorySetting;
import in.anytimework.atwbackend.payroll.statutory.domain.DesignationStatutorySettingRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategory;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryRepository;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Designation statutory switches against the real {@code atw_test} database after V72: the migration (booleans copied
 * as OFF rows, columns dropped), view / schedule / cancel with every rule and text, and the lookup the vacancy cost
 * and the old engine read ("no row = On"). {@code @Transactional}: every test rolls back; each one makes its own
 * designation.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DesignationStatutoryServiceIntegrationTest {

    private static final String REASON = "Integration test";

    @Autowired
    private DesignationStatutoryService service;
    @Autowired
    private DesignationStatutoryLookup lookup;
    @Autowired
    private DesignationStatutorySettingRepository switches;
    @Autowired
    private StatutoryCategoryRepository categories;
    @Autowired
    private IndustryService industryService;
    @Autowired
    private DesignationService designationService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private LocalDate tomorrow() {
        return today().plusDays(1);
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record Fixture(UUID designationId, String name, UUID epf, UUID esic, UUID gratuity) {
    }

    private Fixture aDesignation() {
        UUID industryId = industryService.create(new CreateIndustryRequest("Switch IT Industry " + unique())).id();
        String name = "Switch IT Role " + unique();
        UUID designationId = designationService.create(new CreateDesignationRequest(name, Set.of(industryId), industryId, null)).id();
        Map<String, UUID> byCode = categories.findAll().stream()
                .collect(Collectors.toMap(StatutoryCategory::getCode, StatutoryCategory::getId));
        return new Fixture(designationId, name, byCode.get("EPF"), byCode.get("ESIC"), byCode.get("GRATUITY"));
    }

    private ScheduleDesignationSwitchCommand change(LocalDate from, DesignationSwitchChange... changes) {
        return new ScheduleDesignationSwitchCommand(from, REASON, List.of(changes));
    }

    private BusinessRuleException refused(UUID designationId, ScheduleDesignationSwitchCommand command) {
        Throwable thrown = catchThrowable(() -> service.schedule(designationId, command));
        assertThat(thrown).isInstanceOf(BusinessRuleException.class);
        return (BusinessRuleException) thrown;
    }

    private static Map<String, DesignationStatutoryCategoryView> byCode(DesignationStatutoryView view) {
        return view.categories().stream().collect(Collectors.toMap(DesignationStatutoryCategoryView::code, Function.identity()));
    }

    // ============================================================================================== V72

    @Test
    void v72_copiedOnlyOffSwitches_fromTheStatutoryStartDate_andDroppedTheBooleans() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_name = 'designation' "
                + "AND column_name IN ('pf_enabled', 'esic_enabled', 'gratuity_enabled')", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_name = 'designation' "
                + "AND column_name = 'max_daily_gross_pay_cap'", Integer.class)).isOne();
        List<Map<String, Object>> copied = jdbc.queryForList("SELECT c.code, s.enabled, s.effective_from, s.status, s.created_by "
                + "FROM designation_statutory_setting s JOIN statutory_category c ON c.id = s.statutory_category_id "
                + "WHERE s.reason LIKE 'Copied from the designation''s % switch (V72)'");
        assertThat(copied).allSatisfy(row -> {
            assertThat(row.get("code")).isIn("EPF", "ESIC", "GRATUITY");
            assertThat(row.get("enabled")).isEqualTo(false);
            assertThat(row.get("effective_from").toString()).isEqualTo("2026-01-01");
            assertThat(row.get("status")).isEqualTo("ACTIVE");
            assertThat(row.get("created_by")).isEqualTo("system");
        });
        // ON DELETE: a designation takes its switches with it; a statutory category can't be deleted while used.
        assertThat(jdbc.queryForList("SELECT confdeltype FROM pg_constraint WHERE conrelid = 'designation_statutory_setting'::regclass "
                + "AND contype = 'f' ORDER BY confdeltype", String.class)).containsExactly("c", "r");
    }

    // ============================================================================================== view + lookup

    @Test
    void aNewDesignation_hasEveryCategoryOn_withNoRows() {
        Fixture f = aDesignation();

        DesignationStatutoryView view = service.view(f.designationId(), null);

        assertThat(view.designationName()).isEqualTo(f.name());
        assertThat(view.asOf()).isEqualTo(today());
        assertThat(view.categories())
                .extracting(DesignationStatutoryCategoryView::code, DesignationStatutoryCategoryView::enabled,
                        DesignationStatutoryCategoryView::current)
                .containsExactly(tuple("EPF", true, null), tuple("ESIC", true, null), tuple("GRATUITY", true, null));
        assertThat(lookup.switchesOn(f.designationId(), null)).isEqualTo(DesignationStatutorySwitches.allOn());
        assertThat(lookup.switchesOn(UUID.randomUUID(), today())).isEqualTo(DesignationStatutorySwitches.allOn());
    }

    @Test
    void view_unknownDesignation_is404() {
        assertThatThrownBy(() -> service.view(UUID.randomUUID(), null))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Designation not found");
    }

    // ============================================================================================== schedule

    @Test
    void schedule_epfOffFromTomorrow_followsTheDate() {
        Fixture f = aDesignation();

        DesignationStatutoryChangeResult result = service.schedule(f.designationId(),
                change(tomorrow(), new DesignationSwitchChange(f.epf(), false)));

        assertThat(result.message()).isEqualTo("From " + PayText.date(tomorrow()) + ", " + f.name()
                + ": EPF Off. Until then the current switches stay.");
        DesignationStatutoryCategoryView epfToday = byCode(result.designation()).get("EPF");
        assertThat(epfToday.enabled()).isTrue();
        assertThat(epfToday.upcoming()).singleElement().satisfies(row -> {
            assertThat(row.enabled()).isFalse();
            assertThat(row.effectiveFrom()).isEqualTo(tomorrow());
            assertThat(row.reason()).isEqualTo(REASON);
        });
        DesignationStatutoryCategoryView epfTomorrow = byCode(service.view(f.designationId(), tomorrow())).get("EPF");
        assertThat(epfTomorrow.enabled()).isFalse();
        assertThat(epfTomorrow.current()).isNotNull();

        assertThat(lookup.switchesOn(f.designationId(), today()).epfOn()).isTrue();
        DesignationStatutorySwitches later = lookup.switchesOn(f.designationId(), tomorrow());
        assertThat(later.epfOn()).isFalse();
        assertThat(later.esicOn()).isTrue();
        assertThat(later.gratuityOn()).isTrue();
    }

    @Test
    void schedule_severalCategoriesAtOnce_andBackOnLater() {
        Fixture f = aDesignation();

        assertThat(service.schedule(f.designationId(), change(tomorrow(), new DesignationSwitchChange(f.esic(), false),
                new DesignationSwitchChange(f.gratuity(), false))).message())
                .isEqualTo("From " + PayText.date(tomorrow()) + ", " + f.name() + ": ESIC Off, Gratuity Off. Until then "
                        + "the current switches stay.");
        service.schedule(f.designationId(), change(tomorrow().plusDays(10), new DesignationSwitchChange(f.esic(), true)));

        assertThat(lookup.switchesOn(f.designationId(), tomorrow()).offCategoryCodes()).containsExactlyInAnyOrder("ESIC", "GRATUITY");
        assertThat(lookup.switchesOn(f.designationId(), tomorrow().plusDays(10)).offCategoryCodes()).containsExactly("GRATUITY");
    }

    @Test
    void schedule_basicProblems_areReportedTogether() {
        Fixture f = aDesignation();

        BusinessRuleException e = refused(f.designationId(), new ScheduleDesignationSwitchCommand(today(), "  ", List.of()));

        assertThat(e).hasMessage("The change has 3 problems. Fix them and try again.");
        assertThat(e.getFieldErrors()).containsExactly(
                new ApiError.FieldError("reason", "Reason is required."),
                new ApiError.FieldError("effectiveFrom", "Pick a future date."),
                new ApiError.FieldError("switches", "Pick at least one category to switch."));
    }

    @Test
    void schedule_badItems_unknownCategory_listedTwice_noOnOff() {
        Fixture f = aDesignation();

        BusinessRuleException e = refused(f.designationId(), change(tomorrow(),
                new DesignationSwitchChange(UUID.randomUUID(), false),
                new DesignationSwitchChange(f.epf(), false),
                new DesignationSwitchChange(f.epf(), null)));

        assertThat(e.getFieldErrors()).containsExactly(
                new ApiError.FieldError("switches[0].statutoryCategoryId", "Unknown statutory category."),
                new ApiError.FieldError("switches[2].statutoryCategoryId", "EPF is listed twice."),
                new ApiError.FieldError("switches[2].enabled", "Choose On or Off for EPF."));
    }

    @Test
    void schedule_theSwitchAlreadyInForce_orADateAlreadyTaken_isRefused() {
        Fixture f = aDesignation();
        assertThat(refused(f.designationId(), change(tomorrow(), new DesignationSwitchChange(f.epf(), true))))
                .hasMessage("EPF is already On on " + PayText.date(tomorrow()) + ".");

        service.schedule(f.designationId(), change(tomorrow(), new DesignationSwitchChange(f.epf(), false)));

        assertThat(refused(f.designationId(), change(tomorrow(), new DesignationSwitchChange(f.epf(), true))))
                .hasMessage("A change for EPF from " + PayText.date(tomorrow()) + " is already scheduled. Cancel it first.");
        assertThat(refused(f.designationId(), change(tomorrow().plusDays(3), new DesignationSwitchChange(f.epf(), false))))
                .hasMessage("EPF is already Off on " + PayText.date(tomorrow().plusDays(3)) + ".");
    }

    @Test
    void schedule_unknownDesignation_is404() {
        UUID epf = categories.findAll().get(0).getId();
        assertThatThrownBy(() -> service.schedule(UUID.randomUUID(), change(tomorrow(), new DesignationSwitchChange(epf, false))))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Designation not found");
    }

    // ============================================================================================== cancel

    @Test
    void cancel_aScheduledChange_thenTheDateIsFreeAgain() {
        Fixture f = aDesignation();
        UUID rowId = byCode(service.schedule(f.designationId(), change(tomorrow(), new DesignationSwitchChange(f.epf(), false)))
                .designation()).get("EPF").upcoming().get(0).id();

        DesignationStatutoryChangeResult result = service.cancel(f.designationId(), rowId);

        assertThat(result.message()).isEqualTo("Scheduled change cancelled.");
        assertThat(result.warnings()).isEmpty();
        assertThat(byCode(result.designation()).get("EPF").upcoming()).isEmpty();
        assertThat(lookup.switchesOn(f.designationId(), tomorrow()).epfOn()).isTrue();
        assertThatThrownBy(() -> service.cancel(f.designationId(), rowId))
                .isInstanceOf(BusinessRuleException.class).hasMessage("This change was already cancelled.");
        // The cancelled row stays for the audit trail and no longer blocks its date.
        service.schedule(f.designationId(), change(tomorrow(), new DesignationSwitchChange(f.epf(), false)));
        assertThat(switches.findByDesignationIdOrderByEffectiveFromAscCreatedAtAsc(f.designationId())).hasSize(2);
    }

    @Test
    void cancel_warnsAboutALaterChangeOfTheSameCategory() {
        Fixture f = aDesignation();
        service.schedule(f.designationId(), change(tomorrow(), new DesignationSwitchChange(f.epf(), false)));
        service.schedule(f.designationId(), change(tomorrow().plusDays(5), new DesignationSwitchChange(f.epf(), true)));
        UUID first = switches.findByDesignationIdOrderByEffectiveFromAscCreatedAtAsc(f.designationId()).get(0).getId();

        assertThat(service.cancel(f.designationId(), first).warnings()).containsExactly("The later change from "
                + PayText.date(tomorrow().plusDays(5)) + " was scheduled while this one was, so check that it still makes sense.");
    }

    @Test
    void cancel_aSwitchInForce_orAnotherDesignationsRow_isRefused() {
        Fixture f = aDesignation();
        DesignationStatutorySetting inForce = switches.save(new DesignationStatutorySetting(f.designationId(), f.gratuity(),
                false, today(), REASON));

        assertThatThrownBy(() -> service.cancel(f.designationId(), inForce.getId()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This switch is in force since " + PayText.date(today()) + ". A switch in force can't be "
                        + "cancelled; schedule a new change instead.");
        Fixture other = aDesignation();
        assertThatThrownBy(() -> service.cancel(other.designationId(), inForce.getId()))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Designation switch change not found");
        assertThat(lookup.switchesOn(f.designationId(), today()).gratuityOn()).isFalse();
    }
}
