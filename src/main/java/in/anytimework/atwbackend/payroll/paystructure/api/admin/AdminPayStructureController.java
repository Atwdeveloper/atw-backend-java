package in.anytimework.atwbackend.payroll.paystructure.api.admin;

import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.AddPayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentStatusRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentValidationResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivateRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureDraftResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureFormRulesResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureOrderRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSwitchRowRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureTryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.TryPayStructureRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.UpdatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.ValidatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureComponentService;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureDraftService;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureQueryService;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTryService;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Payroll Setup → Pay Structures (plan §10, design §8.1). Thin: maps requests to service calls and views to
 * responses; {@code PayStructureRules} (through the services) decides every rule. Reads and Try it need
 * {@code payroll.setup_view}; every draft write, validate and the activation check are Super Admin only.
 *
 * <p>Step 1b part 1 has the reads (#1-#4) and the draft lifecycle (#5, #6, #13-#15); part 2 adds the component edits
 * (#7, #8, #10, #17), validate (#9), the order (#11), the switch row (#12) and Try it (#16).</p>
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/pay-structures")
@Tag(name = "Payroll Setup - Pay Structures", description = "How each vacancy type's pay rate is split (Pay Rate "
        + "Breakup), which benefits sit inside or on top (Benefits), and what is paid per event (Extra Pay). One "
        + "global Pay Structure per type; every change goes through a DRAFT that is activated from a date, and an "
        + "activated version is read-only forever. Every draft write sends `expectedRevision` (the structure's "
        + "`revision`); a stale one gives 409. Rule problems come back as 422 `BUSINESS_RULE_VIOLATION` with one "
        + "`fieldErrors` entry per problem.")
public class AdminPayStructureController {

    private final PayStructureQueryService queryService;
    private final PayStructureDraftService draftService;
    private final PayStructureComponentService componentService;
    private final PayStructureTryService tryService;

    public AdminPayStructureController(PayStructureQueryService queryService, PayStructureDraftService draftService,
                                       PayStructureComponentService componentService,
                                       PayStructureTryService tryService) {
        this.queryService = queryService;
        this.draftService = draftService;
        this.componentService = componentService;
        this.tryService = tryService;
    }

    // ================================================================================================== reads

    @GetMapping
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "List Pay Structures", description = """
            **Permission:** `payroll.setup_view`.

            The four Pay Structures in type order (Salary, Daily, Hourly, Piece Rate), each with its `revision` (send \
            it back with every draft write), when and by whom a draft write last changed it, the version in force \
            today, the activated versions that start later, and the draft if there is one.""")
    public ApiResponse<List<PayStructureSummaryResponse>> list() {
        return ApiResponse.ok(queryService.list().stream().map(PayStructureSummaryResponse::from).toList());
    }

    @GetMapping("/form-rules")
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "Form rules of a vacancy type", description = """
            **Permission:** `payroll.setup_view`.

            Everything the component dialog and Try it need, so the screen hardcodes no rule: the sections, every \
            kind with its methods (both the Included and the Not included list), methods, events, the legal limits \
            in force today (with the next scheduled change), the input limits, the statutory categories, the Try-it \
            inputs with their sample defaults and the values Try it assumes, the structure's `revision`, and the \
            draft's "Of which components?" lists when a draft exists.""")
    public ApiResponse<PayStructureFormRulesResponse> formRules(
            @Parameter(description = "SALARY, DAILY, HOURLY or PIECE_RATE.") @RequestParam PayStructureType vacancyType) {
        return ApiResponse.ok(PayStructureFormRulesResponse.from(queryService.formRules(vacancyType)));
    }

    @GetMapping("/{id}/versions")
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "History of a Pay Structure", description = """
            **Permission:** `payroll.setup_view`.

            Every version, newest first: the draft (if any) and every activated version with its date, who \
            activated it and the note. Discarded drafts are not kept.""")
    public ApiResponse<List<PayStructureVersionSummaryResponse>> versions(@PathVariable UUID id) {
        return ApiResponse.ok(queryService.versions(id).stream().map(PayStructureVersionSummaryResponse::from).toList());
    }

    @GetMapping("/{id}/versions/{versionId}")
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "One version in full", description = """
            **Permission:** `payroll.setup_view`.

            The three sections with every component (settings, formula in words, "Company can choose", the \
            built-in's rule), the 100% check, the statutory switch row and "Statutory in words". A draft also \
            carries its full rule check (`checks`: what Activate would block on, and the warnings), which \
            components can be deleted, and which are new or changed since the latest activated version.""")
    public ApiResponse<PayStructureVersionResponse> version(@PathVariable UUID id, @PathVariable UUID versionId) {
        return ApiResponse.ok(PayStructureVersionResponse.from(queryService.version(id, versionId)));
    }

    @PostMapping("/versions/{versionId}/try")
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "Try it: one sample credit", description = """
            **Permission:** `payroll.setup_view`. Saves nothing.

            Works out one sample credit for a draft or an activated version: the earning lines, the statutory \
            rows, the totals (net to wallet, company cost, service fee, GST, total bill), overtime per hour, what \
            each Extra Pay item pays per event, and the notes. Amounts are exact with 6 decimals. The law and the \
            settings are read as of `asOf` (default: today for a draft; the later of today and its date for an \
            activated version). `payRate` and `minimumDailyWage` are required, `units` too on Piece Rate; fields \
            a type does not use are ignored. 422 for a value out of range, a company value that is not a choice or \
            is outside its limits (e.g. `Overtime Pay must be between 1× and 3×.`), a setting with no value on \
            `asOf` (`No value for “GST” on 01-Jan-2027.`), or a version the engine can't work out (no Basic Pay). \
            404 for an unknown version.""")
    public ApiResponse<PayStructureTryResponse> tryIt(@PathVariable UUID versionId,
                                                      @Valid @RequestBody TryPayStructureRequest request) {
        return ApiResponse.ok(PayStructureTryResponse.from(tryService.tryIt(versionId, request.toCommand())));
    }

    // ================================================================================================== draft lifecycle

    @PostMapping("/{id}/draft")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Start a draft", description = """
            **Super Admin only.**

            A copy of the activated version with the highest number (even one that starts in the future): the same \
            components, settings, bases, ticks and statutory switches, numbered one above the highest version. \
            Nothing changes for anyone until the draft is activated. 409 when a draft already exists or the \
            revision is stale.""")
    public ApiResponse<PayStructureDraftResponse> startDraft(@PathVariable UUID id,
                                                             @Valid @RequestBody PayStructureRevisionRequest request) {
        return ApiResponse.ok(PayStructureDraftResponse.from(draftService.startDraft(id, request.expectedRevision())));
    }

    @PostMapping("/{id}/draft/copy-from/{sourceStructureId}")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Copy another vacancy type into the draft", description = """
            **Super Admin only.**

            Copies every component and its settings from the other type's activated version with the highest \
            number into this type's draft (a new draft is created when there is none; otherwise it is replaced). \
            Matching components keep this type's own identity (built-ins by kind, others by name), so company \
            values and reports stay linked. Overtime Pay is never copied into Piece Rate; a base item that has no \
            place here is removed and listed in `warnings`. A built-in this type has but the source lacks is kept, \
            with this type's settings. The statutory switch row becomes the source's. Copy never refuses on rule \
            problems: the draft's `checks` lists them and Activate blocks until they are fixed.""")
    public ApiResponse<PayStructureDraftResponse> copyFrom(@PathVariable UUID id, @PathVariable UUID sourceStructureId,
                                                           @Valid @RequestBody PayStructureRevisionRequest request) {
        return ApiResponse.ok(PayStructureDraftResponse.from(
                draftService.copyFrom(id, sourceStructureId, request.expectedRevision())));
    }

    @PostMapping("/{id}/draft/activation-check")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Activation checks for a date", description = """
            **Super Admin only.** Saves nothing.

            The Activate dialog's list, ✅ lines included: built-ins, methods, bases, the 100% check, an engine run \
            at sample pay rates (no line below 0, at the defaults and at every company limit), the legal limits on \
            that date, unique names, and the date rules (today or later, and after every activated version's \
            date). Activate is refused while any line is BLOCK.""")
    public ApiResponse<PayStructureActivationCheckResponse> activationCheck(
            @PathVariable UUID id, @Valid @RequestBody PayStructureActivationCheckRequest request) {
        return ApiResponse.ok(PayStructureActivationCheckResponse.from(
                draftService.activationCheck(id, request.effectiveFrom())));
    }

    @PostMapping("/{id}/draft/activate")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Activate the draft from a date", description = """
            **Super Admin only.**

            Runs the activation checks again; any BLOCK line gives 422 with every block as a `fieldErrors` entry. \
            Otherwise the draft becomes ACTIVE from the date and is read-only forever. Vacancies published on or \
            after the date get it; running vacancies keep their version until a Super Admin moves them (`POST \
            /admin/payroll/vacancies/pay-terms/move`, step 2e). The ⚠️ lines come back as `warnings`.""")
    public ApiResponse<PayStructureDraftResponse> activate(@PathVariable UUID id,
                                                           @Valid @RequestBody PayStructureActivateRequest request) {
        return ApiResponse.ok(PayStructureDraftResponse.from(draftService.activate(id, request.effectiveFrom(),
                request.note(), request.expectedRevision())));
    }

    @DeleteMapping("/{id}/draft")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Discard the draft", description = """
            **Super Admin only.**

            The draft and its changes are thrown away (components created only in it too); activated versions are \
            not touched. The next draft reuses the number. Returns the structure's list row.""")
    public ApiResponse<PayStructureSummaryResponse> discard(
            @PathVariable UUID id,
            @Parameter(description = "The structure's `revision` (design D16).") @RequestParam long expectedRevision) {
        return ApiResponse.ok(PayStructureSummaryResponse.from(draftService.discard(id, expectedRevision)));
    }

    // ================================================================================================== component edits

    @PostMapping("/{id}/draft/components")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Add a component to the draft", description = """
            **Super Admin only.**

            The section decides the kind: Pay Rate Breakup → Allowance, Benefits → Other Benefit, Extra Pay → Other \
            Extra Pay. The new component is Active and goes at the end of its section (an allowance: last before \
            the balance). Every rule problem gives 422 with one `fieldErrors` entry per problem, `field` being the \
            request property (e.g. `name`, `value`, `baseComponentIds`). The response's `componentId` is the new \
            component's id; the message is the toast (with the gap sentence when a new allowance is missing from \
            a base that holds the balance).""")
    public ApiResponse<PayStructureDraftResponse> addComponent(@PathVariable UUID id,
                                                               @Valid @RequestBody AddPayComponentRequest request) {
        return ApiResponse.ok(PayStructureDraftResponse.from(componentService.addComponent(id, request.section(),
                request.form().toDraft(), request.expectedRevision())));
    }

    @PutMapping("/{id}/draft/components/{componentId}")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Save an edited component", description = """
            **Super Admin only.**

            Send the whole form as the dialog shows it. Saved exactly as the rule checker cleaned it: company \
            limits are dropped in the Pay Rate Breakup, "Included" follows the section, an empty limit becomes the \
            value and an empty payslip name the name. The balance and Cancellation Compensation have no method, \
            value or limits (sending one is refused), and Cancellation Compensation can't be ticked or count as \
            wages. Every rule problem gives 422, one `fieldErrors` entry each. 404 when the draft has no such \
            component.""")
    public ApiResponse<PayStructureDraftResponse> updateComponent(
            @PathVariable UUID id, @PathVariable UUID componentId,
            @Valid @RequestBody UpdatePayComponentRequest request) {
        return ApiResponse.ok(PayStructureDraftResponse.from(componentService.updateComponent(id, componentId,
                request.form().toDraft(), request.expectedRevision())));
    }

    @PostMapping("/{id}/draft/components/validate")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Check a component form without saving", description = """
            **Super Admin only.** Saves nothing, locks nothing.

            Answers exactly what Save would say for the same form: `problems` (what Save would refuse with, same \
            texts and fields), `warnings`, the full rule check after the save, the 100% check, the methods, the \
            "Of which components?" boxes, the formula in words and "Company can choose". Rule problems never make \
            it a 422. 404 for an unknown structure or component or when there is no draft; 400 for a new component \
            without a section.""")
    public ApiResponse<PayComponentValidationResponse> validateComponent(
            @PathVariable UUID id, @Valid @RequestBody ValidatePayComponentRequest request) {
        return ApiResponse.ok(PayComponentValidationResponse.from(componentService.validate(id, request.componentId(),
                request.section(), request.form().toDraft(), request.requestId())));
    }

    @DeleteMapping("/{id}/draft/components/{componentId}")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Delete a component from the draft", description = """
            **Super Admin only.**

            Only a component added in this draft and used in no other component's "Of which components?" list can \
            be deleted. A built-in is refused (the message adds "Make it inactive instead." only when it can be \
            made inactive: never for Basic Pay, the balance, Statutory Bonus or Earned Leave), and so is a \
            component that is in an activated version (make it inactive instead); every reason comes back as a \
            422 `fieldErrors` entry.""")
    public ApiResponse<PayStructureDraftResponse> deleteComponent(
            @PathVariable UUID id, @PathVariable UUID componentId,
            @Parameter(description = "The structure's `revision` (design D16).") @RequestParam long expectedRevision) {
        return ApiResponse.ok(PayStructureDraftResponse.from(componentService.deleteComponent(id, componentId,
                expectedRevision)));
    }

    @PutMapping("/{id}/draft/order")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Reorder the allowances", description = """
            **Super Admin only.**

            Send every allowance of the draft (inactive ones too) in the new order; otherwise 422 `The order must \
            list every allowance of this draft exactly once.` An order that makes an allowance use one worked out \
            after it is refused, e.g. `Can’t use this order: Shift Allowance uses House Rent Allowance, which is \
            worked out after it.` The Pay Rate Breakup is then numbered 1..n: Basic Pay first, the balance last.""")
    public ApiResponse<PayStructureDraftResponse> reorder(@PathVariable UUID id,
                                                          @Valid @RequestBody PayStructureOrderRequest request) {
        return ApiResponse.ok(PayStructureDraftResponse.from(componentService.reorder(id, request.allowanceIds(),
                request.expectedRevision())));
    }

    @PutMapping("/{id}/draft/statutory-categories")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Switch statutory categories on or off", description = """
            **Super Admin only.**

            Changes only the listed categories; the others keep their value. Switching on is refused for a category \
            that is inactive in the law with no scheduled change that makes it active (a category whose first \
            version starts later can be switched on, to prepare the draft). Switching off is always allowed. An \
            unknown category gives 422 `Unknown statutory category.`""")
    public ApiResponse<PayStructureDraftResponse> switchCategories(
            @PathVariable UUID id, @Valid @RequestBody PayStructureSwitchRowRequest request) {
        return ApiResponse.ok(PayStructureDraftResponse.from(componentService.switchCategories(id, request.changes(),
                request.expectedRevision())));
    }

    @PatchMapping("/{id}/draft/components/{componentId}/status")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Make a component active or inactive", description = """
            **Super Admin only.**

            Basic Pay and the balance (always needed) and, since step 1g, Statutory Bonus and Earned Leave (always \
            paid) can never be made inactive: a 422 whose `fieldErrors` entry has no `field`. Making a Pay Rate \
            Breakup or Benefits row active again is refused when the inside of the pay rate would go over 100%. \
            Making a component inactive is otherwise never refused: what it affects (for example a base item that \
            now counts as ₹0) comes back in `warnings`, and Activate blocks later if it must.""")
    public ApiResponse<PayStructureDraftResponse> changeStatus(
            @PathVariable UUID id, @PathVariable UUID componentId,
            @Valid @RequestBody PayComponentStatusRequest request) {
        return ApiResponse.ok(PayStructureDraftResponse.from(componentService.changeStatus(id, componentId,
                request.active(), request.expectedRevision())));
    }
}
