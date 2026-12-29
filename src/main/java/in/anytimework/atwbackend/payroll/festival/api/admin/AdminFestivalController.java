package in.anytimework.atwbackend.payroll.festival.api.admin;

import in.anytimework.atwbackend.payroll.festival.api.admin.dto.FestivalRequest;
import in.anytimework.atwbackend.payroll.festival.application.FestivalDetailView;
import in.anytimework.atwbackend.payroll.festival.application.FestivalSaveResult;
import in.anytimework.atwbackend.payroll.festival.application.FestivalSearchCriteria;
import in.anytimework.atwbackend.payroll.festival.application.FestivalService;
import in.anytimework.atwbackend.payroll.festival.application.FestivalView;
import in.anytimework.atwbackend.payroll.festival.domain.FestivalStatus;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/festivals")
@Tag(name = "Payroll - Festivals", description = "Each company's festival calendar (payroll redesign step 2f): a date, "
        + "a name, a Festival Pay multiplier and what it covers (all the company's vacancies, the vacancies at some "
        + "addresses, or chosen vacancies). A worker who works a festival is paid the day plus (multiplier − 1) × the "
        + "day's pay; a Salary worker is paid the day whether or not they come; other workers who skip it have a day "
        + "off. Dated tomorrow or later (India time), changed or deleted until the day before, locked from its date. "
        + "The company owner is emailed on every add, change and delete. Rule problems come back as 422 "
        + "`BUSINESS_RULE_VIOLATION` with `fieldErrors` (`date`, `name`, `multiplier`, `scope`, `siteIds[0]`, "
        + "`vacancyIds[1]` ...).")
public class AdminFestivalController {

    private final FestivalService festivalService;
    private final CurrentAdmin currentAdmin;

    public AdminFestivalController(FestivalService festivalService, CurrentAdmin currentAdmin) {
        this.festivalService = festivalService;
        this.currentAdmin = currentAdmin;
    }

    @GetMapping
    @PreAuthorize("@authz.has('payroll.view_festivals') or @authz.has('payroll.manage_festivals')")
    @Operation(summary = "List festivals", description = """
            **Permission:** `payroll.view_festivals` or `payroll.manage_festivals`.

            A page of festivals, by date unless sorted otherwise (sort keys: `festivalDate`, `name`, `multiplier`, \
            `createdAt`, `updatedAt`). `editable` says whether a row can still be changed or deleted.""")
    public ApiResponse<PageResponse<FestivalView>> list(
            @Parameter(description = "Only this company's festivals.") @RequestParam(required = false) UUID companyId,
            @Parameter(description = "Festivals on or after this date.")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "Festivals on or before this date.")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "Only ACTIVE or only DELETED festivals; both when left out.")
            @RequestParam(required = false) FestivalStatus status,
            @SortDefault(sort = "festivalDate", direction = Sort.Direction.ASC) Pageable pageable) {
        return ApiResponse.ok(festivalService.list(new FestivalSearchCriteria(companyId, from, to, status), pageable));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('payroll.view_festivals') or @authz.has('payroll.manage_festivals')")
    @Operation(summary = "One festival", description = """
            **Permission:** `payroll.view_festivals` or `payroll.manage_festivals`.

            The festival, the running vacancies it covers on its date (with each one's Festival Pay limits from its \
            pay terms that day; `festivalPayActive=false` pays no extra) and its history (each add, change and delete \
            with who and when, as its email told the company). 404 when it doesn't exist.""")
    public ApiResponse<FestivalDetailView> get(@PathVariable UUID id) {
        return ApiResponse.ok(festivalService.get(id));
    }

    @PostMapping
    @PreAuthorize("@authz.has('payroll.manage_festivals')")
    @Operation(summary = "Add a festival", description = """
            **Permission:** `payroll.manage_festivals`.

            Refused (422): a date before tomorrow (India time); no name, or over 80 characters; a multiplier below 1, \
            over 4 decimals, or outside the Festival Pay limits of any running vacancy it covers (the error lists \
            them, e.g. `2.5× is outside the Festival Pay limits of VAC0000012 (1× to 2×)`; nothing is clamped); a SITE \
            festival with no address or an address of another company; a VACANCY festival with no vacancy, or one \
            that isn't a published vacancy of the company running on the date; a vacancy that another active \
            festival already covers that day (`scope`). A covered vacancy whose pay terms have Festival Pay switched \
            off only adds a `warnings` entry. The company owner is emailed.""")
    public ApiResponse<FestivalSaveResult> create(@Valid @RequestBody FestivalRequest request) {
        return ApiResponse.ok(festivalService.create(request.toCommand(), currentAdmin.id().orElse(null)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@authz.has('payroll.manage_festivals')")
    @Operation(summary = "Change a festival", description = """
            **Permission:** `payroll.manage_festivals`.

            The same rules as Add. Only an active festival dated tomorrow or later can change (422 from its date), to \
            a date that is tomorrow or later; the company can't change. Sending it exactly as it is saves nothing \
            (`changed=false`) and sends no email; otherwise the company owner is emailed what changed.""")
    public ApiResponse<FestivalSaveResult> update(@PathVariable UUID id, @Valid @RequestBody FestivalRequest request) {
        return ApiResponse.ok(festivalService.update(id, request.toCommand(), currentAdmin.id().orElse(null)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@authz.has('payroll.manage_festivals')")
    @Operation(summary = "Delete a festival", description = """
            **Permission:** `payroll.manage_festivals`.

            Only before its date (422 from its date, or when already deleted). The row stays with status DELETED, \
            who and when; that day becomes an ordinary working day. Earned Leave a Salary worker applied for on it \
            is drawn again (unpaid when none is left). The company owner is emailed.""")
    public ApiResponse<FestivalView> delete(@PathVariable UUID id) {
        return ApiResponse.ok(festivalService.delete(id, currentAdmin.id().orElse(null)));
    }
}
