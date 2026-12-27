package in.anytimework.atwbackend.payroll.paystructure.api.admin;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.VacancyCostPreviewRequest;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayOptionsView;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayTermsServiceImpl;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayTermsView;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Vacancy pay terms (plan §10 "Vacancy pay terms", step 1e): the pay part of the vacancy form, its live cost box and
 * a published vacancy's locked terms. Thin: {@link VacancyPayTermsServiceImpl} decides everything. All three are
 * vacancy information, so they need {@code vacancy.view}.
 *
 * <p>The responses are the service's records as they are ({@link VacancyPayOptionsView}, {@link VacancyPayQuote},
 * {@link VacancyPayTermsView}): they hold no entity and are the shapes the vacancy endpoints return too.</p>
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll")
@Tag(name = "Payroll - Vacancy pay terms", description = "The pay part of the vacancy form: which Benefits and Extra "
        + "Pay the company may set and within which limits (from the vacancy type's Pay Structure version in force), "
        + "the live cost box (the same engine as Try it and payroll), and a published vacancy's locked pay terms. "
        + "Publishing a vacancy locks the version, the values and the quote.")
public class AdminVacancyPayTermsController {

    private final VacancyPayTermsServiceImpl service;
    private final VacancyPayTermsService terms;

    public AdminVacancyPayTermsController(VacancyPayTermsServiceImpl service, VacancyPayTermsService terms) {
        this.service = service;
        this.terms = terms;
    }

    @Operation(summary = "Pay options for the vacancy form", description = """
            **Permission:** `vacancy.view`.

            Every active Benefit and Extra Pay component of the vacancy type's Pay Structure version in force \
            today, in calculation order, with its default, lower and upper limit and unit. Show a field only when \
            `editable` is true (lower below upper); otherwise the fixed value is used. Overtime Pay also has its \
            base as read-only text (`baseText`, set by admin) and its `startsAfter` hours. `legalMinimum` is the \
            law's floor in force today for Bonus, Salary EL and Overtime: a Bonus below it blocks publish, an \
            Overtime below it only warns. `overtimeOffered` is true when the version has an active Overtime Pay \
            with a value: show the vacancy's "Overtime allowed" switch only then (a vacancy that allows overtime \
            without it is refused with a `fieldErrors` entry on `overtimeAllowed`).""")
    @Parameter(name = "vacancyType", description = "SALARY, DAILY, HOURLY or PIECE_RATE.")
    @GetMapping("/pay-options")
    @PreAuthorize("@authz.has('vacancy.view')")
    public ApiResponse<VacancyPayOptionsView> payOptions(@RequestParam PayStructureType vacancyType) {
        return ApiResponse.ok(service.payOptions(vacancyType));
    }

    @Operation(summary = "Live cost preview for the vacancy form", description = """
            **Permission:** `vacancy.view`.

            Quotes the form as typed, without saving: one month for Salary, one shift for Daily, Hourly and Piece \
            Rate, on today's Pay Structure version, settings, law, minimum wage and the designation's statutory \
            switches. Gives the lines, the statutory rows, the totals (`grandTotal` is the company's bill with \
            GST), what one overtime hour pays, "Paid per event, on top", the minimum-wage check, and `blocks` (what \
            would stop publish) and `warnings`. A value outside its limits, a shift with no paid hours or missing \
            setup is a 422 with one `fieldErrors` entry per problem.""")
    @PostMapping("/cost-preview")
    @PreAuthorize("@authz.has('vacancy.view')")
    public ApiResponse<VacancyPayQuote> costPreview(@Valid @RequestBody VacancyCostPreviewRequest request) {
        return ApiResponse.ok(terms.preview(request.toFacts()));
    }

    @Operation(summary = "A vacancy's locked pay terms", description = """
            **Permission:** `vacancy.view`.

            The periods of a published vacancy's pay terms, oldest first: the PUBLISH period, then each later one \
            a Super Admin added from a future date by moving the vacancy to a newer Pay Structure version (MOVE) \
            or by breaking the lock on its values (LOCK_BREAK); earlier periods stay as history. Each has the Pay \
            Structure version, the complete values (every active Benefit and Extra Pay component, the fixed ones \
            too) and the quote saved with it. `effectiveTo` is the period's last day (the day before the next \
            period starts; null for the last one), `status` is ENDED, IN_FORCE or SCHEDULED on today's date (IST), \
            and `changeId` names the change that added a MOVE or LOCK_BREAK period (null for PUBLISH). Each value \
            also has its version's limits (`companyMin`, `companyMax`; `startsAfterMin` and `startsAfterMax` for \
            Overtime Pay) and `breakable`: a Super Admin may break the lock on it (a company choice, not Festival \
            Pay). A lock break starts from the last period, so read `breakable` there. A SCHEDULED period with a \
            `changeId` can still be cancelled (Super Admin only): \
            `GET /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}` shows the change and \
            `POST /api/v1/admin/payroll/vacancies/pay-terms/changes/{changeId}/cancel` cancels it. 404 when the \
            vacancy has none (not published, or no such vacancy).""")
    @Parameter(name = "vacancyId", description = "Vacancy id.")
    @GetMapping("/vacancies/{vacancyId}/pay-terms")
    @PreAuthorize("@authz.has('vacancy.view')")
    public ApiResponse<VacancyPayTermsView> payTerms(@PathVariable UUID vacancyId) {
        return ApiResponse.ok(service.payTerms(vacancyId));
    }
}
