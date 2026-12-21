package in.anytimework.atwbackend.vacancy.api.admin;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CompanyRef;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.DesignationRef;
import in.anytimework.atwbackend.vacancy.api.admin.dto.UpdateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.UpdateVacancyTypeFieldConfigRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCostPreviewResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyPayValueRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyStatusHistoryResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyTypeFieldConfigResponse;
import in.anytimework.atwbackend.vacancy.application.CreateVacancyCommand;
import in.anytimework.atwbackend.vacancy.application.UpdateVacancyCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyCostPreviewView;
import in.anytimework.atwbackend.vacancy.application.VacancySearchCriteria;
import in.anytimework.atwbackend.vacancy.application.VacancyService;
import in.anytimework.atwbackend.vacancy.application.VacancyStatusHistoryView;
import in.anytimework.atwbackend.vacancy.application.VacancyTypeFieldConfigService;
import in.anytimework.atwbackend.vacancy.application.VacancyTypeFieldConfigUpsertCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyTypeFieldConfigView;
import in.anytimework.atwbackend.vacancy.application.VacancyView;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldKey;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Vacancy CRUD, the draft-to-published lifecycle action, its status-history audit trail, a live
 * cost-preview read, and the vacancy-type dynamic-field-config sub-resource - the ATW-admin-facing side
 * of the vacancy module. Every mutating AND read endpoint requires the matching {@code vacancy.*}
 * permission, checked server-side via {@code @PreAuthorize("@authz.has(...)")}, mirroring
 * {@code AdminCompanyController}'s own precedent exactly - this class performs no authorization logic of
 * its own beyond that annotation, and no business logic beyond building/unwrapping
 * {@code VacancyService}/{@code VacancyTypeFieldConfigService}'s own Command/View types.
 *
 * <p><strong>Deliberately NOT in this controller / this round</strong> (confirmed out of scope - see the
 * workflow brief this module was built from): cancellation and lock-override actions (the
 * {@code vacancy.cancel} permission code is seeded already - see {@code V47__vacancy_platform_rate_permissions.sql} -
 * but deliberately left unwired to any endpoint here; the cancel / shorten flow arrives with the payroll
 * redesign's Cancellation Compensation, Phase 2), leave requests, notifications, and any worker-facing API.
 * Direct-assign and applicant visibility live in {@link AdminVacancyApplicationController}. The
 * {@code vacancy_lock_override_log} table and its bare entity already exist (forward FK consistency only)
 * but have no service/controller/business logic at all yet. (The old {@code vacancy_cancellation}/
 * {@code vacancy_cancellation_tier} placeholders and the unused {@code vacancy.view_applicants}/
 * {@code vacancy.assign_worker} codes were removed by {@code V67__cleanup_unused_placeholders.sql}.)</p>
 *
 * <p><strong>Known, flagged limitation - {@link CompanyRef#companyCode()}:</strong> always {@code null}
 * on every response from this controller this phase. See {@link CompanyRef}'s own class Javadoc for the
 * full reasoning (in short: {@code VacancyView} only batch-resolves the company's name, not its code,
 * and extending that is a tiny but out-of-scope-for-this-stage change to {@code VacancyService}).</p>
 */
@Tag(name = "Admin - Vacancies", description = "Vacancy CRUD, the DRAFT -> PUBLISHED lifecycle action (a "
        + "fail-closed gate: payroll checks and locks the pay terms), its status-history audit "
        + "trail, a live cost-preview read, and the vacancy-type dynamic-field-config sub-resource. Every "
        + "endpoint - read or write - requires the matching vacancy.* permission.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/vacancies")
public class AdminVacancyController {

    private final VacancyService vacancyService;
    private final VacancyTypeFieldConfigService fieldConfigService;

    public AdminVacancyController(VacancyService vacancyService, VacancyTypeFieldConfigService fieldConfigService) {
        this.vacancyService = vacancyService;
        this.fieldConfigService = fieldConfigService;
    }

    @Operation(summary = "List vacancies", description = """
            **Permission:** `vacancy.view`.

            Paginated, multiselect-filterable (`status`, `vacancyType`, `designationId`), single-valued- \
            filterable (`companyId`), free-text-searchable (`search` matches `vacancyCode`, \
            case-insensitive substring) list, returned as the same `VacancyResponse` the single-GET \
            endpoint uses (this codebase's locked list-vs-view DTO rule: one shared Response whenever \
            every field is cheap to batch-resolve for a whole page - `company`/`designation` names are, \
            exactly like Designation's own precedent). Default sort is `createdAt,desc`. Allowed `sort` \
            values: `vacancyCode`, `status`, `vacancyType`, `payRate`, `startDate`, `endDate`, `createdAt`.

            **Filters** - every one is optional and independent; a non-empty multiselect filter matches \
            ANY of its own values (an OR within that filter), and every non-empty filter is ANDed \
            together with the others.""")
    @Parameter(name = "status", description = "Filter by one or more lifecycle statuses. Omit for every status.")
    @Parameter(name = "vacancyType", description = "Filter by one or more pay-structure types. Omit for every type.")
    @Parameter(name = "companyId", description = "Filter to exactly one company's postings. Omit for every company.")
    @Parameter(name = "designationId", description = "Filter by one or more designations. Omit for every designation.")
    @Parameter(name = "search", description = "Case-insensitive substring match against vacancyCode.", example = "VAC0000123")
    @GetMapping
    @PreAuthorize("@authz.has('vacancy.view')")
    public ApiResponse<PageResponse<VacancyResponse>> list(
            @RequestParam(required = false) Set<VacancyStatus> status,
            @RequestParam(required = false) Set<VacancyType> vacancyType,
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) Set<UUID> designationId,
            @RequestParam(required = false) String search,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        VacancySearchCriteria criteria = new VacancySearchCriteria(status, vacancyType, companyId, designationId, search);
        return ApiResponse.ok(mapPage(vacancyService.list(criteria, pageable), AdminVacancyController::toResponse));
    }

    @Operation(summary = "Get a vacancy", description = "**Permission:** `vacancy.view`. Full detail, "
            + "including the company's pay picks (`payValues`). The locked pay terms of a published vacancy are at "
            + "GET /api/v1/admin/payroll/vacancies/{id}/pay-terms.")
    @Parameter(name = "id", description = "Vacancy id.")
    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('vacancy.view')")
    public ApiResponse<VacancyResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(vacancyService.get(id)));
    }

    @Operation(summary = "Create a draft vacancy", description = """
            **Permission:** `vacancy.create`.

            Creates the vacancy in status `DRAFT` - every field is freely editable afterward via Update \
            while it stays `DRAFT`; no lock tier applies yet and the minimum-wage/bonus/payroll-rate \
            checks only run later, at Publish, so an admin can start drafting a vacancy before every rate \
            is configured. `vacancyCode` is server-generated (never supplied by the caller).

            **Validation:** `companyId` must reference an existing, currently `ACTIVE` company; \
            `companyAddressId` must belong to that company; `designationId` must reference an existing \
            designation; `endDate` must not be before `startDate`; `headcountRequired`/`payRate` must be \
            positive. `weekOffDays`, when given, must name real days of the week (enforced by this \
            field's type). `payValues`: each must be a company choice of the vacancy type's Pay Structure \
            version in force today (see GET /api/v1/admin/payroll/pay-options), at most once, inside its \
            limits - a 422 with one `fieldErrors` entry (`payValues[i].value` etc.) per problem.""")
    @PostMapping
    @PreAuthorize("@authz.has('vacancy.create')")
    public ApiResponse<VacancyResponse> create(@Valid @RequestBody CreateVacancyRequest request) {
        return ApiResponse.ok(toResponse(vacancyService.create(toCreateCommand(request))));
    }

    @Operation(summary = "Update a vacancy", description = """
            **Permission:** `vacancy.edit`.

            A full replacement of every editable field (not a partial PATCH) - submit the complete \
            desired new state every time, even for fields you don't intend to change. Which fields may \
            actually change depends on this vacancy's CURRENT status, re-checked against a freshly-locked \
            row so a concurrent update/publish can never be missed:

            - **While `DRAFT`:** every field below is freely, bidirectionally editable.
            - **Tier 1 - locked forever the instant status first becomes `PUBLISHED`:** `designationId`, \
              `companyAddressId`, `vacancyType`, shift times, lunch terms, `weekOffDays` (compared as an \
              order-independent set), `overtimeAllowed`, `payoutFrequency`, `payValues` (compared as a \
              set; payroll locks the complete values at publish), `transportSafetyConfirmed`.
            - **Tier 2 - locked only once `PUBLISHED` *and* a worker has already joined \
              (`firstApplicantAt` is set):** `startDate`, trial-period terms (including \
              `trialPeriodHours`), `autoRefillEnabled`, `minimumRating`.
            - **Directional once `PUBLISHED` (freely bidirectional while `DRAFT`):** `payRate` \
              (increase-only), `headcountRequired` (increase-only, and never below the number of workers \
              already filled, in every status), `endDate` (extend-only, never moved earlier).

            While `DRAFT`, `payValues` are checked against the (submitted) vacancy type's Pay Structure \
            exactly as on Create. A submitted value equal to the vacancy's current value for a locked field \
            always succeeds as a no-op - only an ACTUAL change to a locked field is rejected (422). `companyId` can never be \
            changed at all (no field for it here); status/publish have their own dedicated actions below.""")
    @Parameter(name = "id", description = "Vacancy id.")
    @PutMapping("/{id}")
    @PreAuthorize("@authz.has('vacancy.edit')")
    public ApiResponse<VacancyResponse> update(@PathVariable UUID id, @Valid @RequestBody UpdateVacancyRequest request) {
        return ApiResponse.ok(toResponse(vacancyService.update(id, toUpdateCommand(request))));
    }

    @Operation(summary = "Publish a draft vacancy", description = """
            **Permission:** `vacancy.publish`.

            No request body. The single Phase 1 lifecycle transition: `DRAFT` -> `PUBLISHED`. A \
            **fail-closed gate** - nothing is ever silently skipped or defaulted because a rate or setting \
            is missing:

            1. Must currently be `DRAFT`.
            2. If the shift overlaps the night shift window (a Payroll Setting), `transportSafetyConfirmed` \
               must already be true.
            3. **Payroll's pay checks** - the same engine as the cost preview: the vacancy type's Pay \
               Structure version in force today, the minimum wage for the address's state and the \
               designation's skill category, and every setting the engine needs must exist; the pay rate \
               after the Benefits inside it must reach the minimum wage (Daily/Hourly on one shift, Salary \
               on a month of the "salary minimum-wage check: days" setting; Piece Rate is not checked); \
               Bonus must reach its legal minimum and Salary EL (days of pay) its floor. Every problem comes \
               back in one 422 (`fieldErrors`). Overtime below the legal multiplier only warns.
            4. **Gross-pay cap, SALARY/DAILY only**: the quote's gross pay per day (pay rate plus the \
               Benefits paid on top; Salary divided by the check days) against the designation's daily cap. \
               When set and exceeded: `WARN` allows publishing with a warning in `warnings`; `BLOCK` \
               rejects.
            5. On success: payroll **locks** the Pay Structure version, the complete values (every active \
               Benefit and Extra Pay component) and the quote (see GET \
               /api/v1/admin/payroll/vacancies/{id}/pay-terms), `publishedAt` is stamped, and the transition \
               is recorded in the status-history audit trail below. A later Pay Structure change never \
               touches this vacancy.""")
    @Parameter(name = "id", description = "Vacancy id.")
    @PostMapping("/{id}/publish")
    @PreAuthorize("@authz.has('vacancy.publish')")
    public ApiResponse<VacancyResponse> publish(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(vacancyService.publish(id)));
    }

    @Operation(summary = "Live cost preview", description = """
            **Permission:** `vacancy.view`.

            The vacancy's cost from the payroll engine - the same quote as POST \
            /api/v1/admin/payroll/cost-preview - for one worker (one month for Salary, one shift for Daily, \
            Hourly and Piece Rate), and `totalForHeadcount` = the quote's `totals.grandTotal` x the CURRENT \
            `headcountRequired` (always read live; headcount may increase after publish).

            A `DRAFT` is quoted on today's Pay Structure version with its `payValues`; a published vacancy \
            (`locked: true`) on the version and values payroll locked at publish, with its CURRENT \
            `payRate` and today's law and settings.""")
    @Parameter(name = "id", description = "Vacancy id.")
    @GetMapping("/{id}/cost-preview")
    @PreAuthorize("@authz.has('vacancy.view')")
    public ApiResponse<VacancyCostPreviewResponse> costPreview(@PathVariable UUID id) {
        return ApiResponse.ok(toCostPreviewResponse(vacancyService.costPreview(id)));
    }

    @Operation(summary = "List a vacancy's status history", description = "**Permission:** `vacancy.view`. "
            + "Every lifecycle transition this vacancy has ever had, newest first - an immutable audit trail.")
    @Parameter(name = "id", description = "Vacancy id.")
    @GetMapping("/{id}/status-history")
    @PreAuthorize("@authz.has('vacancy.view')")
    public ApiResponse<PageResponse<VacancyStatusHistoryResponse>> statusHistory(@PathVariable UUID id, Pageable pageable) {
        return ApiResponse.ok(mapPage(vacancyService.listStatusHistory(id, pageable), AdminVacancyController::toHistoryResponse));
    }

    @Operation(summary = "Delete a draft vacancy", description = """
            **Permission:** `vacancy.delete`.

            **Hard**-deletes the vacancy (a real SQL DELETE, not a soft delete - nothing references a \
            `DRAFT` vacancy yet, so there is no history worth preserving).

            **Precondition:** rejected with a 422 unless this vacancy is currently `DRAFT`. Once \
            `PUBLISHED`, a vacancy is never deleted - the only way out is cancellation (not yet available \
            this phase).""")
    @Parameter(name = "id", description = "Vacancy id.")
    @DeleteMapping("/{id}")
    @PreAuthorize("@authz.has('vacancy.delete')")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        vacancyService.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "List vacancy-type field configuration", description = """
            **Permission:** `vacancy.manage_field_config`.

            All 20 rows (4 vacancy types x 5 configurable fields), ordered by `vacancyType` then \
            `fieldKey` - effectively already grouped by type. Unpaginated: this table can never grow past \
            20 rows (no create/delete endpoint exists for it). Purely descriptive of the vacancy \
            create/edit FORM for the frontend - whether a field should be shown, and what to pre-fill when \
            it is hidden. The backend never enforces `visible` as a validation rule; a hidden field's \
            submitted value on Create/Update is still accepted.""")
    @GetMapping("/type-field-config")
    @PreAuthorize("@authz.has('vacancy.manage_field_config')")
    public ApiResponse<List<VacancyTypeFieldConfigResponse>> listFieldConfig() {
        return ApiResponse.ok(fieldConfigService.list().stream().map(AdminVacancyController::toFieldConfigResponse).toList());
    }

    @Operation(summary = "Update one vacancy-type field's configuration", description = """
            **Permission:** `vacancy.manage_field_config`.

            Every (`vacancyType`, `fieldKey`) pair always has exactly one existing row (all 20 are seeded \
            upfront), so this is always an in-place update of `visible`/`defaultValue` - never a true \
            insert. Returns 404 in the should-never-happen case the pair is somehow missing, rather than \
            silently creating a new row.""")
    @Parameter(name = "vacancyType", description = "Vacancy type half of the pair to update.")
    @Parameter(name = "fieldKey", description = "Field half of the pair to update.")
    @PutMapping("/type-field-config/{vacancyType}/{fieldKey}")
    @PreAuthorize("@authz.has('vacancy.manage_field_config')")
    public ApiResponse<VacancyTypeFieldConfigResponse> updateFieldConfig(@PathVariable VacancyType vacancyType,
            @PathVariable VacancyTypeFieldKey fieldKey, @Valid @RequestBody UpdateVacancyTypeFieldConfigRequest request) {
        VacancyTypeFieldConfigUpsertCommand command = new VacancyTypeFieldConfigUpsertCommand(vacancyType, fieldKey,
                request.visible(), request.defaultValue());
        return ApiResponse.ok(toFieldConfigResponse(fieldConfigService.upsert(command)));
    }

    private static CreateVacancyCommand toCreateCommand(CreateVacancyRequest request) {
        return new CreateVacancyCommand(request.companyId(), request.companyAddressId(), request.designationId(),
                request.vacancyType(), request.headcountRequired(), request.payRate(), request.startDate(),
                request.endDate(), request.shiftStartTime(), request.shiftEndTime(), request.lunchDurationMinutes(),
                request.lunchPaid(), request.foodProvided(), toWeekOffDayNames(request.weekOffDays()),
                request.overtimeAllowed(), request.payoutFrequency(), toPayValues(request.payValues()),
                request.transportSafetyConfirmed(), request.trialPeriodDays(), request.trialPeriodHours(),
                request.trialPeriodPaid(), request.autoRefillEnabled(), request.minimumRating());
    }

    private static UpdateVacancyCommand toUpdateCommand(UpdateVacancyRequest request) {
        return new UpdateVacancyCommand(request.designationId(), request.companyAddressId(), request.vacancyType(),
                request.shiftStartTime(), request.shiftEndTime(), request.lunchDurationMinutes(), request.lunchPaid(),
                request.foodProvided(), toWeekOffDayNames(request.weekOffDays()), request.overtimeAllowed(),
                request.payoutFrequency(), toPayValues(request.payValues()), request.transportSafetyConfirmed(),
                request.startDate(), request.trialPeriodDays(), request.trialPeriodHours(), request.trialPeriodPaid(),
                request.autoRefillEnabled(), request.minimumRating(), request.payRate(),
                request.headcountRequired(), request.endDate());
    }

    private static List<VacancyPayValue> toPayValues(List<VacancyPayValueRequest> values) {
        return values == null ? List.of() : values.stream().map(VacancyPayValueRequest::toValue).toList();
    }

    /** The service's Command types take the raw, not-yet-validated {@code List<String>} day names - see {@code CreateVacancyCommand}'s own Javadoc for why. */
    private static List<String> toWeekOffDayNames(Set<DayOfWeek> weekOffDays) {
        return weekOffDays == null ? List.of() : weekOffDays.stream().map(Enum::name).toList();
    }

    private static VacancyResponse toResponse(VacancyView view) {
        CompanyRef company = new CompanyRef(view.companyId(), null, view.companyName());
        DesignationRef designation = new DesignationRef(view.designationId(), view.designationName());
        return new VacancyResponse(view.id(), view.vacancyCode(), company, view.companyAddressId(), designation,
                view.vacancyType(), view.status(), view.headcountRequired(), view.headcountFilled(), view.payRate(),
                view.startDate(), view.endDate(), view.shiftStartTime(), view.shiftEndTime(), view.lunchDurationMinutes(),
                view.lunchPaid(), view.foodProvided(), view.weekOffDays(), view.overtimeAllowed(),
                view.payoutFrequency(),
                view.payValues().stream().map(v -> new VacancyResponse.PayValue(v.componentId(), v.value(),
                        v.startsAfterHours())).toList(),
                view.transportSafetyConfirmed(), view.trialPeriodDays(),
                view.trialPeriodHours(), view.trialPeriodPaid(), view.autoRefillEnabled(), view.minimumRating(),
                view.firstApplicantAt(), view.publishedAt(), view.warnings(), view.createdAt());
    }

    private static VacancyCostPreviewResponse toCostPreviewResponse(VacancyCostPreviewView view) {
        return new VacancyCostPreviewResponse(view.vacancyId(), view.headcountRequired(), view.locked(), view.quote(),
                view.totalForHeadcount());
    }

    private static VacancyStatusHistoryResponse toHistoryResponse(VacancyStatusHistoryView view) {
        return new VacancyStatusHistoryResponse(view.id(), view.fromStatus(), view.toStatus(), view.reason(),
                view.changedBy(), view.changedAt());
    }

    private static VacancyTypeFieldConfigResponse toFieldConfigResponse(VacancyTypeFieldConfigView view) {
        return new VacancyTypeFieldConfigResponse(view.id(), view.vacancyType(), view.fieldKey(), view.visible(),
                view.defaultValue());
    }

    /** No {@code PageResponse.map(...)} exists on purpose (it is a plain transport record, not a functor) - mirrors {@code AdminCompanyController}'s identical helper, reconstructing one with its content mapped and every paging field intact. */
    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
