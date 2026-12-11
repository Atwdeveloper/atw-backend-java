package in.anytimework.atwbackend.vacancy.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyRefillSignalResponse;
import in.anytimework.atwbackend.vacancy.application.VacancyRefillSignalService;
import in.anytimework.atwbackend.vacancy.application.VacancyRefillSignalView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.function.Function;

/**
 * Read-only visibility over the auto-refill TRIGGER signal this phase introduces - see
 * {@code vacancy.application.VacancyRefillSignalService}'s own class Javadoc for the full design and why
 * this is a data-visibility endpoint only, never a candidate-outreach/notification action (that engine
 * does not exist in this codebase and is explicitly out of scope this round).
 */
@Tag(name = "Admin - Vacancy Refill Signals", description = "Vacancies currently flagged as needing a "
        + "replacement worker (auto-refill signal). Every endpoint requires `vacancy_refill.view`.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/vacancies/refill-signals")
public class AdminVacancyRefillSignalController {

    private final VacancyRefillSignalService service;

    public AdminVacancyRefillSignalController(VacancyRefillSignalService service) {
        this.service = service;
    }

    @Operation(summary = "List OPEN auto-refill signals", description = """
            **Permission:** `vacancy_refill.view`.

            Every vacancy currently flagged OPEN (its slot opened up - a worker exited or was removed, or \
            an end-date extension left a worker's own participation ending early - and it is still worth \
            refilling: `autoRefillEnabled`, below headcount, and at least the admin-configured minimum days \
            remain before the vacancy's own `endDate`). Closes automatically once a replacement is \
            actually assigned via direct-assign.

            Optionally filtered to one company's own vacancies (`companyId`). This endpoint only ever \
            shows this signal as data - it does not search for, contact, or notify any replacement worker \
            (no such engine exists in this codebase yet).""")
    @Parameter(name = "companyId", description = "Filter to exactly one company's own vacancies. Omit for every company.")
    @GetMapping
    @PreAuthorize("@authz.has('vacancy_refill.view')")
    public ApiResponse<PageResponse<VacancyRefillSignalResponse>> listOpen(
            @RequestParam(required = false) UUID companyId, Pageable pageable) {
        return ApiResponse.ok(mapPage(service.listOpen(companyId, pageable), AdminVacancyRefillSignalController::toResponse));
    }

    private static VacancyRefillSignalResponse toResponse(VacancyRefillSignalView view) {
        return new VacancyRefillSignalResponse(view.id(), view.vacancyId(), view.vacancyCode(), view.companyId(),
                view.triggeredAt(), view.triggeredReason(), view.status(), view.closedAt(), view.createdAt());
    }

    /** No {@code PageResponse.map(...)} exists on purpose (it is a plain transport record, not a functor) - mirrors every other controller's identical helper. */
    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
