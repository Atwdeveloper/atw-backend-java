package in.anytimework.atwbackend.payroll.deduction.application;

import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Deduction Types against the real {@code atw_test} database after V71: the seeds, add/edit/status with every rule
 * and text, the Super Admin rule for types without approval (decision U1), and the database backstops (unique name,
 * no delete while a deduction uses the type). {@code @Transactional}: every test rolls back, so the four seeds are
 * all each test sees.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DeductionTypeServiceIntegrationTest {

    private static final boolean SUPER_ADMIN = true;
    private static final boolean NOT_SUPER_ADMIN = false;

    @Autowired
    private DeductionTypeService service;
    @Autowired
    private DeductionTypeNames names;
    @Autowired
    private JdbcTemplate jdbc;

    private DeductionTypeView seed(String name) {
        return service.list(null).stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    private BusinessRuleException refused(Runnable action) {
        Throwable thrown = catchThrowable(action::run);
        assertThat(thrown).isInstanceOf(BusinessRuleException.class);
        return (BusinessRuleException) thrown;
    }

    // ============================================================================================== V71

    @Test
    void list_hasTheFourSeedsInScreenOrder_onlyCustomNeedsApproval() {
        assertThat(service.list(null))
                .extracting(DeductionTypeView::name, DeductionTypeView::payslipName, DeductionTypeView::needsApproval,
                        DeductionTypeView::displayOrder, DeductionTypeView::status)
                .containsExactly(
                        tuple("Food", "Food", false, 1, ActiveStatus.ACTIVE),
                        tuple("Accommodation", "Accommodation", false, 2, ActiveStatus.ACTIVE),
                        tuple("Travel", "Travel", false, 3, ActiveStatus.ACTIVE),
                        tuple("Custom", "Other deduction", true, 4, ActiveStatus.ACTIVE));
        assertThat(service.list(ActiveStatus.ACTIVE)).hasSize(4);
        assertThat(service.list(ActiveStatus.INACTIVE)).isEmpty();
    }

    @Test
    void v71_droppedTheOldColumnAndCheck_andAddedTheTypeIdAndPermission() {
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns "
                + "WHERE table_name = 'worker_deduction' AND column_name LIKE 'deduction_type%'", String.class))
                .containsExactly("deduction_type_id");
        assertThat(jdbc.queryForObject("SELECT is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'worker_deduction' AND column_name = 'deduction_type_id'", String.class)).isEqualTo("NO");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conname = 'chk_worker_deduction_custom_approval_only'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT confdeltype FROM pg_constraint WHERE conname = 'fk_worker_deduction_deduction_type'",
                String.class)).isEqualTo("r"); // ON DELETE RESTRICT
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_permission WHERE code = 'payroll.deduction_type_manage'",
                Integer.class)).isOne();
    }

    // ============================================================================================== add

    @Test
    void create_withApproval_byAnyManager_cleansTheName_defaultsThePayslipName_andGoesLast() {
        DeductionTypeChangeResult result = service.create(new DeductionTypeCommand("  Uniform    wash ", "  ", true), NOT_SUPER_ADMIN);

        assertThat(result.deductionType())
                .extracting(DeductionTypeView::name, DeductionTypeView::payslipName, DeductionTypeView::needsApproval,
                        DeductionTypeView::displayOrder, DeductionTypeView::status)
                .containsExactly("Uniform wash", "Uniform wash", true, 5, ActiveStatus.ACTIVE);
        assertThat(result.message()).isEqualTo("Added Uniform wash. No code change needed.");
        assertThat(service.list(null)).extracting(DeductionTypeView::name).last().isEqualTo("Uniform wash");
    }

    @Test
    void create_withoutApproval_isSuperAdminOnly() {
        assertThatThrownBy(() -> service.create(new DeductionTypeCommand("Canteen", null, false), NOT_SUPER_ADMIN))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only a Super Admin can add a deduction type that needs no approval.");
        assertThat(service.list(null)).hasSize(4);

        DeductionTypeView canteen = service.create(new DeductionTypeCommand("Canteen", "Canteen meals", false), SUPER_ADMIN)
                .deductionType();
        assertThat(canteen.needsApproval()).isFalse();
        assertThat(canteen.payslipName()).isEqualTo("Canteen meals");
    }

    @Test
    void create_duplicateName_ignoresCapitalLettersAndSpaces() {
        BusinessRuleException e = refused(() -> service.create(new DeductionTypeCommand("f O o D", null, true), SUPER_ADMIN));

        assertThat(e).hasMessage("“f O o D” already exists (names ignore capital letters and spaces).");
        assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field).containsExactly("name");
    }

    @Test
    void create_severalProblems_areReportedTogether() {
        BusinessRuleException e = refused(() -> service.create(new DeductionTypeCommand("   ", "x".repeat(101), null), SUPER_ADMIN));

        assertThat(e).hasMessage("The change has 3 problems. Fix them and try again.");
        assertThat(e.getFieldErrors()).containsExactly(
                new ApiError.FieldError("name", "Name is required."),
                new ApiError.FieldError("payslipName", "Payslip name can have at most 100 characters."),
                new ApiError.FieldError("needsApproval", "Choose whether this type needs approval."));
    }

    @Test
    void create_tooLongName_isRefused() {
        assertThat(refused(() -> service.create(new DeductionTypeCommand("n".repeat(101), null, true), SUPER_ADMIN)))
                .hasMessage("Name can have at most 100 characters.");
    }

    // ============================================================================================== edit

    @Test
    void update_renameAndPayslipName_byAnyManager_keepingApprovalOff() {
        DeductionTypeView food = seed("Food");

        DeductionTypeChangeResult result = service.update(food.id(), new DeductionTypeCommand("Meals", "Canteen meals", false),
                NOT_SUPER_ADMIN);

        assertThat(result.deductionType())
                .extracting(DeductionTypeView::name, DeductionTypeView::payslipName, DeductionTypeView::needsApproval,
                        DeductionTypeView::displayOrder)
                .containsExactly("Meals", "Canteen meals", false, 1);
        assertThat(result.message()).isEqualTo("Saved Meals. Deductions already made keep the approval they started with.");
        assertThat(names.of(List.of(food.id()))).containsEntry(food.id(), "Meals");
    }

    @Test
    void update_switchingApprovalOn_isAllowedForAnyManager_switchingItOff_isSuperAdminOnly() {
        DeductionTypeView travel = seed("Travel");
        assertThat(service.update(travel.id(), new DeductionTypeCommand("Travel", null, true), NOT_SUPER_ADMIN)
                .deductionType().needsApproval()).isTrue();

        DeductionTypeView custom = seed("Custom");
        assertThatThrownBy(() -> service.update(custom.id(), new DeductionTypeCommand("Custom", "Other deduction", false),
                NOT_SUPER_ADMIN))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only a Super Admin can switch approval off for a deduction type.");
        assertThat(seed("Custom").needsApproval()).isTrue();

        assertThat(service.update(custom.id(), new DeductionTypeCommand("Custom", "Other deduction", false), SUPER_ADMIN)
                .deductionType().needsApproval()).isFalse();
    }

    @Test
    void update_itsOwnNameInOtherCapitals_isFine_anotherTypesName_isRefused() {
        DeductionTypeView food = seed("Food");

        assertThat(service.update(food.id(), new DeductionTypeCommand("FOOD", null, false), NOT_SUPER_ADMIN)
                .deductionType().name()).isEqualTo("FOOD");
        assertThat(refused(() -> service.update(food.id(), new DeductionTypeCommand("Travel", null, false), NOT_SUPER_ADMIN)))
                .hasMessage("“Travel” already exists (names ignore capital letters and spaces).");
    }

    @Test
    void update_unknownId_is404() {
        assertThatThrownBy(() -> service.update(UUID.randomUUID(), new DeductionTypeCommand("X", null, true), SUPER_ADMIN))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Deduction type not found");
    }

    // ============================================================================================== status

    @Test
    void changeStatus_inactiveStopsNewDeductions_andBackToActive() {
        DeductionTypeView travel = seed("Travel");

        assertThat(service.changeStatus(travel.id(), ActiveStatus.INACTIVE).message())
                .isEqualTo("Travel is now Inactive: new deductions can't use it; existing ones keep applying.");
        assertThat(service.changeStatus(travel.id(), ActiveStatus.INACTIVE).message()).isEqualTo("Travel is already Inactive.");
        assertThat(service.list(ActiveStatus.ACTIVE)).extracting(DeductionTypeView::name).doesNotContain("Travel");

        BusinessRuleException e = refused(() -> service.requireUsable(travel.id()));
        assertThat(e).hasMessage("“Travel” is Inactive. Pick an active deduction type.");
        assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field).containsExactly("deductionTypeId");

        assertThat(service.changeStatus(travel.id(), ActiveStatus.ACTIVE).message()).isEqualTo("Travel is Active again.");
        assertThat(service.requireUsable(travel.id())).isEqualTo(new UsableDeductionType(travel.id(), "Travel", false));
    }

    @Test
    void requireUsable_unknownId_is404_andCustomNeedsApproval() {
        assertThatThrownBy(() -> service.requireUsable(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Deduction type not found");
        assertThat(service.requireUsable(seed("Custom").id()).needsApproval()).isTrue();
    }

    // ============================================================================================== backstops

    @Test
    void database_uniqueNameIndex_ignoresCapitalLettersAndSpaces() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO deduction_type (id, name, payslip_name, needs_approval, display_order) "
                + "VALUES (gen_random_uuid(), ' ac commo DATION ', 'x', true, 9)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_deduction_type_name_normalized");
    }

    @Test
    void names_ofAnEmptySet_isEmpty() {
        assertThat(names.of(List.of())).isEmpty();
    }
}
