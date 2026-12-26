package in.anytimework.atwbackend.masterdata.api.admin;

import in.anytimework.atwbackend.masterdata.api.admin.dto.BulkUpdateMinimumWageRateStatusRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.MinimumWageRateFilterOptionsResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.MinimumWageRatePreviewResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.MinimumWageRateResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateSearchCriteria;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateService;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Minimum-wage rate CRUD. No update/edit endpoint for the rate value itself - see
 * {@code MinimumWageRate}'s Javadoc; a rate change is always a new {@code create} with a new
 * {@code effectiveFrom}. Also deliberately has no delete/bulk-delete endpoint at all - see
 * {@code MinimumWageRateService}'s Javadoc for why deleting statutory history rows is never
 * appropriate here, unlike the delete-with-guards pattern used by other masterdata entities.
 * Every endpoint requires the matching {@code minimum_wage.*} permission; a late government notice also needs a
 * Super Admin (checked by the service, payroll redesign step 2d, AS-34).
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/masterdata/minimum-wage-rates")
@Tag(name = "Masterdata - Minimum Wage Rates", description = "The statutory minimum daily wage for a (state, "
        + "skill category) pair, effective from a given date. Rows are IMMUTABLE once created and this entity "
        + "has NO edit and NO delete/bulk-delete endpoint at all - a rate change is always a brand-new "
        + "`create` carrying its own `effectiveFrom`, never an in-place edit, and a row is never removed - this "
        + "table is an append-only statutory history needed to reconstruct exactly what rate legally applied on "
        + "any past payroll date. A new rate starts tomorrow or later; a date that has already started is saved "
        + "only as a late government notice (Super Admin, with a reason), which replaces the rate saved for that "
        + "same date, if any. Only a rate that hasn't started can be switched off (`POST /{id}/status` -> "
        + "`INACTIVE`), and a rate switched off stays off. Saving a rate, or switching off a future one, emails "
        + "the affected companies' owners; `POST /preview` shows who is affected before saving. "
        + "This is also the ONE masterdata entity that is paginated even on List: unlike "
        + "Department/Industry/Designation/Skill/Skill Category (small, bounded reference lists), this table "
        + "grows without bound as rates change over the years.")
public class AdminMinimumWageRateController {

    private final MinimumWageRateService minimumWageRateService;

    public AdminMinimumWageRateController(MinimumWageRateService minimumWageRateService) {
        this.minimumWageRateService = minimumWageRateService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('minimum_wage.view')")
    @Operation(summary = "List minimum wage rates", description = """
            Permission: `minimum_wage.view`.

            Paginated, multiselect-filterable, sortable list of rate rows (every version of every \
            state/skill-category pair, not just the currently-effective one - use `GET /current` for the \
            main listing's "one row per pair" view, or `GET /effective` to resolve a single applicable rate as \
            of a date). Filtered to one `stateIds`/`skillCategoryIds` pair, this endpoint doubles as the \
            per-pair history drill-down (past, current, and future-dated versions for that exact pair). \
            Default page size is 100, max 500. Default sort \
            is `effectiveFrom,desc`. Allowed `sort` values: `effectiveFrom`, `minDailyRate`, `status`, \
            `createdAt` - any other value returns 400 VALIDATION_ERROR. There is no free-text `search` here - a \
            rate row has no name/label of its own to search by; use the `stateIds`/`skillCategoryIds` filters \
            instead.""")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of rates",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = MinimumWageRateResponse.class), examples = @ExampleObject(value = """
                            {
                              "success": true,
                              "data": {
                                "content": [
                                  {
                                    "id": "4a5b6c7d-8e9f-4a1b-9c2d-3e4f5a6b7c8d",
                                    "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2",
                                    "stateName": "Rajasthan",
                                    "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a",
                                    "skillCategoryName": "Skilled",
                                    "minDailyRate": 650.00,
                                    "effectiveFrom": "2026-04-01",
                                    "status": "ACTIVE",
                                    "lateNotice": false
                                  }
                                ],
                                "page": 0, "size": 100, "totalElements": 1, "totalPages": 1, "first": true, "last": true
                              },
                              "error": null
                            }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Unsupported `sort` property",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "VALIDATION_ERROR", "message": "Cannot sort by 'stateName'. Allowed fields: createdAt, effectiveFrom, minDailyRate, status", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }""")))
    })
    public ApiResponse<PageResponse<MinimumWageRateResponse>> list(
            @Parameter(description = "Return only rates for one of these states. Repeat the param for multiple values. Omit for every state.")
            @RequestParam(required = false) Set<UUID> stateIds,
            @Parameter(description = "Return only rates for one of these skill categories. Repeat the param for multiple values. Omit for every skill category.")
            @RequestParam(required = false) Set<UUID> skillCategoryIds,
            @Parameter(description = "Return only rates whose status is one of these values - e.g. only ACTIVE "
                    + "to see live rows, or only INACTIVE to see the ones switched off or replaced by a late government "
                    + "notice. Omit for every status.")
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @Parameter(description = "Standard Spring page/size/sort params - see this operation's description.")
            @SortDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        return ApiResponse.ok(minimumWageRateService.list(
                new MinimumWageRateSearchCriteria(stateIds, skillCategoryIds, statuses), pageable));
    }

    @GetMapping("/current")
    @PreAuthorize("@authz.has('minimum_wage.view')")
    @Operation(summary = "List the current rate for every (state, skill category) pair", description = """
            Permission: `minimum_wage.view`.

            The main "Minimum Wage" screen's listing: exactly ONE row per (state, skill category) pair - \
            whichever version is currently in force as of `asOf` (defaults to today, server clock) - instead of \
            every historical version. Uses the identical effective-rate rule as `GET /effective` (the latest \
            `ACTIVE` row with `effectiveFrom <= asOf`), just resolved for every pair at once. A pair with no \
            `ACTIVE` row in force as of `asOf` simply does not appear (same as `GET /effective` returning 404 \
            for that pair) - it is never reported as an error.

            To see a specific pair's full version history (past and future-dated rows), call `GET /` (the \
            full-history endpoint above) filtered to that exact `stateIds`/`skillCategoryIds` pair - no separate \
            history endpoint exists, since that filter already does exactly this.

            Every row here is `ACTIVE` by construction, so there is no `statuses` filter and `status` is not a \
            sortable field here (unlike `GET /`). Allowed `sort` values: `effectiveFrom`, `minDailyRate`, \
            `createdAt`.""")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of current rates, one per (state, skill category) pair",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = MinimumWageRateResponse.class), examples = @ExampleObject(value = """
                            {
                              "success": true,
                              "data": {
                                "content": [
                                  {
                                    "id": "4a5b6c7d-8e9f-4a1b-9c2d-3e4f5a6b7c8d",
                                    "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2",
                                    "stateName": "Rajasthan",
                                    "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a",
                                    "skillCategoryName": "Skilled",
                                    "minDailyRate": 650.00,
                                    "effectiveFrom": "2026-04-01",
                                    "status": "ACTIVE",
                                    "lateNotice": false
                                  }
                                ],
                                "page": 0, "size": 100, "totalElements": 1, "totalPages": 1, "first": true, "last": true
                              },
                              "error": null
                            }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Unsupported `sort` property",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "VALIDATION_ERROR", "message": "Cannot sort by 'status'. Allowed fields: createdAt, effectiveFrom, minDailyRate", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }""")))
    })
    public ApiResponse<PageResponse<MinimumWageRateResponse>> listCurrent(
            @Parameter(description = "Return only pairs for one of these states. Repeat the param for multiple values. Omit for every state.")
            @RequestParam(required = false) Set<UUID> stateIds,
            @Parameter(description = "Return only pairs for one of these skill categories. Repeat the param for multiple values. Omit for every skill category.")
            @RequestParam(required = false) Set<UUID> skillCategoryIds,
            @Parameter(description = "Date to resolve each pair's current rate as of, `yyyy-MM-dd`. Defaults to today (server clock) when omitted.", example = "2026-04-15")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @Parameter(description = "Standard Spring page/size/sort params - see this operation's description.")
            @SortDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        return ApiResponse.ok(minimumWageRateService.listCurrent(
                new MinimumWageRateSearchCriteria(stateIds, skillCategoryIds, null), asOf, pageable));
    }

    @GetMapping("/filter-options")
    @PreAuthorize("@authz.has('minimum_wage.view')")
    @Operation(summary = "Scoped filter-dropdown options for this listing", description = """
            Permission: `minimum_wage.view`.

            Only the states/skill categories actually referenced by at least one rate row today - not every \
            masterdata state/skill-category - for populating this screen's own filter dropdowns.""")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Scoped filter options",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = MinimumWageRateFilterOptionsResponse.class), examples = @ExampleObject(value = """
                            { "success": true, "data": { "states": [ { "id": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2", "name": "Rajasthan", "code": "RJ" } ], "skillCategories": [ { "id": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a", "name": "Skilled", "code": "SKC0000001" } ] }, "error": null }""")))
    })
    public ApiResponse<MinimumWageRateFilterOptionsResponse> filterOptions() {
        return ApiResponse.ok(minimumWageRateService.filterOptions());
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('minimum_wage.view')")
    @Operation(summary = "Get a minimum wage rate by id", description = "Permission: `minimum_wage.view`.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Rate found",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = MinimumWageRateResponse.class), examples = @ExampleObject(value = """
                            { "success": true, "data": { "id": "4a5b6c7d-8e9f-4a1b-9c2d-3e4f5a6b7c8d", "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2", "stateName": "Rajasthan", "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a", "skillCategoryName": "Skilled", "minDailyRate": 650.00, "effectiveFrom": "2026-04-01", "status": "ACTIVE", "lateNotice": false }, "error": null }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Unknown rate id",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "RESOURCE_NOT_FOUND", "message": "Minimum wage rate not found", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }""")))
    })
    public ApiResponse<MinimumWageRateResponse> get(@Parameter(description = "Rate id.", required = true) @PathVariable UUID id) {
        return ApiResponse.ok(minimumWageRateService.get(id));
    }

    @GetMapping("/effective")
    @PreAuthorize("@authz.has('minimum_wage.view')")
    @Operation(summary = "Resolve the single rate in force for a state/skill-category as of a date", description = """
            Permission: `minimum_wage.view`.

            Resolves the one rate row that was legally in force for the given (state, skill category) pair as \
            of `asOf` - the latest `ACTIVE` row with `effectiveFrom <= asOf`. This is the endpoint payroll/wage \
            calculations should call, rather than listing every version and picking one client-side.""")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Effective rate resolved",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = MinimumWageRateResponse.class), examples = @ExampleObject(value = """
                            { "success": true, "data": { "id": "4a5b6c7d-8e9f-4a1b-9c2d-3e4f5a6b7c8d", "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2", "stateName": "Rajasthan", "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a", "skillCategoryName": "Skilled", "minDailyRate": 650.00, "effectiveFrom": "2026-04-01", "status": "ACTIVE", "lateNotice": false }, "error": null }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No ACTIVE rate configured for this state/skill-category as of that date",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "RESOURCE_NOT_FOUND", "message": "No minimum wage rate configured for this state/skill-category as of 2024-01-01", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }""")))
    })
    public ApiResponse<MinimumWageRateResponse> effective(
            @Parameter(description = "State id.", required = true) @RequestParam UUID stateId,
            @Parameter(description = "Skill category id.", required = true) @RequestParam UUID skillCategoryId,
            @Parameter(description = "Date to resolve the rate as of, `yyyy-MM-dd`. Defaults to today (server clock) when omitted.", example = "2026-04-15")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ApiResponse.ok(minimumWageRateService.resolveEffective(stateId, skillCategoryId, asOf));
    }

    @PostMapping
    @PreAuthorize("@authz.has('minimum_wage.create')")
    @Operation(summary = "Create a new minimum wage rate version", description = """
            Permission: `minimum_wage.create`; a late government notice also needs a Super Admin.

            Always creates a new, independent, immutable version - there is no request type for editing an \
            existing rate's value. Validation: `stateId`/`skillCategoryId` required and must reference existing \
            rows; `minDailyRate` required, > 0, up to 8 integer and 2 fraction digits; `effectiveFrom` required; \
            `reason` at most 500 characters.

            Dates: a new rate starts tomorrow or later (India date); today or earlier is refused with 422. A date \
            that has already started is saved only as a late government notice: `lateNotice: true`, by a Super \
            Admin (anyone else gets 403), with a `reason` (422 without one), for today or earlier (422 for a \
            future date). A late notice for a date that already has an `ACTIVE` rate replaces it: that rate is \
            switched off and the new one names it in `replacesRateId`. Credits already made from that date keep \
            the old minimum wage: nothing is posted automatically, staff settle them by hand.

            Other rules: a future-dated rate must not collide with an `ACTIVE` rate of the same (`stateId`, \
            `skillCategoryId`, `effectiveFrom`) (409): to change a rate that hasn't started, switch it off \
            (`POST /{id}/status`), then create the new one. A rate equal to the one already in force on that \
            date is refused (422). Saving emails the owners of the companies with running vacancies of this state \
            and skill category, after the save (a failed email never undoes it). `POST /preview` runs the same \
            checks and shows who is affected, without saving.""")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Rate created",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = MinimumWageRateResponse.class), examples = @ExampleObject(value = """
                            { "success": true, "data": { "id": "4a5b6c7d-8e9f-4a1b-9c2d-3e4f5a6b7c8d", "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2", "stateName": "Rajasthan", "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a", "skillCategoryName": "Skilled", "minDailyRate": 700.00, "effectiveFrom": "2027-04-01", "status": "ACTIVE", "lateNotice": false }, "error": null }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "`stateId`/`skillCategoryId` does not exist, or a request-body field failed validation",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "VALIDATION_ERROR", "message": "Unknown state.", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "A late government notice asked by someone who isn't a Super Admin",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "ACCESS_DENIED", "message": "You do not have permission to perform this action", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "A future-dated rate on a date that already has an ACTIVE rate for this state/skill-category",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "CONFLICT", "message": "An active rate for this state and skill category already starts on 1 Apr 2027. Switch it off first (only a rate that hasn't started can be switched off), then create the new one.", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "A date the late-notice option doesn't allow, a late notice without a reason, or the rate already in force on that date",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "BUSINESS_RULE_VIOLATION", "message": "A minimum wage starts from tomorrow (2 Nov 2026) or later. A date that has already started is saved only as a late government notice (Super Admin, with a reason).", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }""")))
    })
    public ApiResponse<MinimumWageRateResponse> create(@Valid @RequestBody CreateMinimumWageRateRequest request) {
        return ApiResponse.ok(minimumWageRateService.create(request));
    }

    @PostMapping("/preview")
    @PreAuthorize("@authz.has('minimum_wage.create')")
    @Operation(summary = "Preview a new minimum wage rate before saving it", description = """
            Permission: `minimum_wage.create`; previewing a late government notice also needs a Super Admin.

            Takes the same body as `POST /` and runs the same checks in the same order, with the same errors \
            (400, 403, 409, 422), but saves nothing. Returns the rate before and after, what changes in words, \
            the warnings (a late government notice; the rate it replaces; a later rate already saved) and \
            `impact`: the running vacancies, workers and companies of this state and skill category, what their \
            bills and wages change by per day (`minimumWageMoney`), and for a late notice the credits already \
            made from its date (`alreadyCredited`), which are settled by hand. Counts use today's designations, \
            company addresses and assignments. `impact` has the same shape as the statutory and Payroll Settings \
            previews' (`statutoryMoney` is always absent here).""")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Preview worked out; nothing saved",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = MinimumWageRatePreviewResponse.class), examples = @ExampleObject(value = """
                            {
                              "success": true,
                              "data": {
                                "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2",
                                "stateName": "Rajasthan",
                                "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a",
                                "skillCategoryName": "Skilled",
                                "effectiveFrom": "2027-04-01",
                                "lateNotice": false,
                                "rateBefore": 650.00,
                                "rateAfter": 700.00,
                                "changes": [ "Minimum wage, Rajasthan · Skilled: ₹650.00 → ₹700.00 a day, from 1 Apr 2027." ],
                                "warnings": [],
                                "impact": {
                                  "countedOn": "2027-04-01",
                                  "scope": "Running vacancies whose designation is in this skill category, at a company address in this state",
                                  "vacancies": 3, "workers": 40, "companies": 1, "companiesNotified": true,
                                  "topCompanies": [ { "companyId": "1d2e3f4a-5b6c-4d7e-8f90-a1b2c3d4e5f6", "companyName": "Acme Packaging Pvt Ltd", "vacancies": 3, "workers": 40 } ],
                                  "minimumWageMoney": { "vacanciesBelow": 2, "workersBelow": 18, "companyBillChangePerDay": 1450.00, "workerWagesChangePerDay": 1260.00, "vacanciesQuoted": 3, "vacanciesNotQuoted": 0, "notes": [] },
                                  "notes": [ "Counts are the vacancies published and running on or after 01-Apr-2027 and the workers assigned to them today." ]
                                }
                              },
                              "error": null
                            }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "The same refusals as `POST /`",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "BUSINESS_RULE_VIOLATION", "message": "A late government notice needs a reason, for example the government notification's number and date.", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }""")))
    })
    public ApiResponse<MinimumWageRatePreviewResponse> preview(@Valid @RequestBody CreateMinimumWageRateRequest request) {
        return ApiResponse.ok(MinimumWageRatePreviewResponse.from(minimumWageRateService.preview(request)));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.has('minimum_wage.toggle_status')")
    @Operation(summary = "Set a rate's status", description = """
            Permission: `minimum_wage.toggle_status`. Explicit target status, not a blind toggle; there is no \
            delete endpoint for this entity (see this tag's description).

            `INACTIVE` switches off a rate that hasn't started yet (its `effectiveFrom` is after today, India \
            date), e.g. one entered by mistake; the companies told about it get a "withdrawn" email. Only a rate \
            that hasn't started can be switched off: a rate that has started is history for the days it covered \
            (422); to correct it, a Super Admin saves a late government notice for the same date (`POST /`). \
            `ACTIVE` is refused (422) for a rate that was switched off: it stays off - create it again with a \
            future date, or a Super Admin saves a late government notice. Asking for the status a rate already \
            has changes nothing and returns it as it is.""")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Status updated",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = MinimumWageRateResponse.class), examples = @ExampleObject(value = """
                            { "success": true, "data": { "id": "4a5b6c7d-8e9f-4a1b-9c2d-3e4f5a6b7c8d", "stateId": "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2", "stateName": "Rajasthan", "skillCategoryId": "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a", "skillCategoryName": "Skilled", "minDailyRate": 700.00, "effectiveFrom": "2027-04-01", "status": "INACTIVE", "lateNotice": false }, "error": null }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Unknown rate id",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "RESOURCE_NOT_FOUND", "message": "Minimum wage rate not found", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "Switching off a rate that has started, or switching on a rate that was switched off",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "BUSINESS_RULE_VIOLATION", "message": "A minimum wage that has already started can't be switched off: it is history for the days it covered. To correct it, a Super Admin saves a late government notice for the same date.", "fieldErrors": null, "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }""")))
    })
    public ApiResponse<MinimumWageRateResponse> updateStatus(
            @Parameter(description = "Rate id.", required = true) @PathVariable UUID id,
            @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(minimumWageRateService.updateStatus(id, request.status()));
    }

    @PostMapping("/bulk-status")
    @PreAuthorize("@authz.has('minimum_wage.toggle_status')")
    @Operation(summary = "Set status for several rates at once", description = """
            Permission: `minimum_wage.toggle_status`. The same rules as `POST /{id}/status`, per id - e.g. \
            withdrawing several future rates in one call. Partial success is normal; check `data.failures` for \
            any id that was skipped and why (the refusal text, or "Not found"); the others still change. No \
            bulk-delete counterpart exists - this entity never has a delete endpoint at all.""")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Batch processed (see `data.successCount` / `data.failures`)",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = BulkActionResult.class), examples = @ExampleObject(value = """
                            { "success": true, "data": { "successCount": 1, "failures": [ { "id": "5b6c7d8e-9f0a-4b1c-8d2e-3f4a5b6c7d8e", "reason": "A minimum wage that has already started can't be switched off: it is history for the days it covered. To correct it, a Super Admin saves a late government notice for the same date." }, { "id": "99999999-9999-4999-8999-999999999999", "reason": "Not found" } ] }, "error": null }"""))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "`ids` was empty",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class), examples = @ExampleObject(value = """
                            { "success": false, "data": null, "error": { "code": "VALIDATION_ERROR", "message": "Request validation failed", "fieldErrors": [ { "field": "ids", "message": "must not be empty" } ], "timestamp": "2026-11-01T10:25:00Z", "traceId": "303a4b5c6d071829" } }""")))
    })
    public ApiResponse<BulkActionResult> bulkUpdateStatus(@Valid @RequestBody BulkUpdateMinimumWageRateStatusRequest request) {
        return ApiResponse.ok(minimumWageRateService.bulkUpdateStatus(request.ids(), request.status()));
    }
}
