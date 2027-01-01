package in.anytimework.atwbackend.vacancy.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.vacancy.api.admin.dto.DirectAssignWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.RemoveWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyApplicationResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.WorkerRef;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.function.Function;

/**
 * Direct-assign / remove-worker / list-applications - the admin-facing activation of
 * {@code vacancy_application}'s previously-inert scaffolding (see
 * {@code vacancy.application.VacancyApplicationService}'s own class Javadoc for the full business rules
 * and concurrency discipline this controller relies on). A separate controller class from
 * {@link AdminVacancyController} (same package, same {@code /admin/vacancies} base path, distinct
 * {@code .../applications...} sub-paths - no routing conflict between the two), gated by the NEW
 * {@code vacancy_application.*} permission codes introduced by {@code V52__vacancy_application_assignment.sql}
 * (the older, never-wired {@code vacancy.assign_worker}/{@code vacancy.view_applicants} codes they replaced
 * were removed by {@code V67__cleanup_unused_placeholders.sql}). This class performs no business logic beyond
 * building/unwrapping {@code VacancyApplicationService}'s own Command/View types, same division of
 * responsibility as {@link AdminVacancyController}.
 *
 * <p><strong>Both mutating actions are POST, not DELETE</strong> - a deliberate choice, especially for
 * remove-worker: that action carries a non-trivial JSON body ({@code removalReason}/{@code exitRating}/
 * {@code companyCaused}), and a DELETE request body is not uniformly supported by every HTTP client/
 * proxy, so POST avoids that ambiguity entirely for both endpoints uniformly.</p>
 */
@Tag(name = "Admin - Vacancy Applications", description = "Direct-assign a worker to a published vacancy, "
        + "remove an already-assigned worker, and list a vacancy's applications/assignments. Every "
        + "endpoint requires the matching vacancy_application.* permission.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/vacancies")
public class AdminVacancyApplicationController {

    private final VacancyApplicationService service;
    private final CurrentAdmin currentAdmin;

    public AdminVacancyApplicationController(VacancyApplicationService service, CurrentAdmin currentAdmin) {
        this.service = service;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "Directly assign a worker to a vacancy", description = """
            **Permission:** `vacancy_application.assign`.

            Places a worker into this vacancy immediately - arrives already-decided (status `ACCEPTED`), \
            never a pending request awaiting the worker's own response.

            **Validation (422 unless noted):** the vacancy must currently be `PUBLISHED`; it must have an \
            open slot (`headcountFilled < headcountRequired`); the worker must exist and currently be \
            `ACTIVE` (400 otherwise); the worker must not already be actively assigned to this same \
            vacancy; a worker assigned now must have a working day left. Their day 1 is the first shift \
            whose check-in window is still open now - today's, tomorrow's once today's shift has ended, or \
            `startDate` when that is later (never an earlier date, even while a night shift is still \
            running) - and the first day from there that is neither in `weekOffDays` nor a company festival \
            must not be after `endDate`. Otherwise: "This vacancy has no working day left: a worker assigned \
            now could first work on 2026-12-01, after its end date (2026-11-30). Extend the vacancy's end date \
            first." (or, when every day is a week-off, "This vacancy has no working day: every day of the week \
            is a week-off."; or, when every working day left is a festival, "...every working day from X to its \
            end date (Y) is a festival...").

            **One booking per worker per day:** the worker must have no other active booking that shares a \
            day with this vacancy (the other booking's day 1 to its end date, against this vacancy's first \
            working day left to its end date; dates only, not shift times). Otherwise 422: "This worker is \
            already booked on vacancy VAC0000001 from 2026-11-25 to 2026-12-05, which shares days with this \
            vacancy (...). A worker can have only one booking on any day: end the other booking first, or \
            choose another worker." A per-worker lock makes two assigns of the same worker take turns.

            On success: increments `headcountFilled`, and - only the first time this vacancy ever gets an \
            accepted application - stamps `firstApplicantAt` (gates this vacancy's Tier 2 field locks, \
            see `AdminVacancyController`'s own Update docs).""")
    @Parameter(name = "vacancyId", description = "Vacancy id.")
    @PostMapping("/{vacancyId}/applications/assign")
    @PreAuthorize("@authz.has('vacancy_application.assign')")
    public ApiResponse<VacancyApplicationResponse> directAssign(@PathVariable UUID vacancyId,
            @Valid @RequestBody DirectAssignWorkerRequest request) {
        VacancyApplicationView view = service.directAssign(vacancyId, request.workerId(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(toResponse(view));
    }

    @Operation(summary = "Remove a worker from a vacancy", description = """
            **Permission:** `vacancy_application.remove`.

            Ends the worker's CURRENTLY-ACTIVE assignment on this vacancy (company/admin-initiated, not \
            driven by attendance - the attendance-driven endings, auto-exit and day-1 no-show, are the \
            attendance module's, not this endpoint's). Rejected (422) if the worker has no currently-active \
            assignment on this vacancy.

            `removalReason` and `exitRating` (1-5) are REQUIRED unless `companyCaused` is true (rejected \
            400 if missing when required). `companyCaused` means the removal is due to the COMPANY itself \
            (e.g. suspended/ended), not the worker's fault - in that case both fields are genuinely \
            optional and carry no rating impact.

            On success: decrements `headcountFilled`. If the worker is checked in at that moment (a day \
            checked in, never checked out), they can't check out any more: moments later, in the \
            background, that day is flagged as a forgotten check-out, its check-out pre-filled at the \
            removal time (or at the shift end, when that came first), and it waits in the attendance \
            approvals queue (`FORGOTTEN_CHECKOUT`). This endpoint does NOT search for, queue, or notify \
            a replacement worker - `headcountFilled` dropping back below `headcountRequired` on a \
            `PUBLISHED`, `autoRefillEnabled` vacancy IS itself the "needs a replacement" signal a later \
            phase queries for (see `VacancyApplicationService`'s own Javadoc).""")
    @Parameter(name = "vacancyId", description = "Vacancy id.")
    @PostMapping("/{vacancyId}/applications/remove")
    @PreAuthorize("@authz.has('vacancy_application.remove')")
    public ApiResponse<VacancyApplicationResponse> removeWorker(@PathVariable UUID vacancyId,
            @Valid @RequestBody RemoveWorkerRequest request) {
        VacancyApplicationView view = service.removeWorker(vacancyId, request.workerId(), request.removalReason(),
                request.exitRating(), request.companyCaused(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(toResponse(view));
    }

    @Operation(summary = "List a vacancy's applications/assignments", description = "**Permission:** "
            + "`vacancy_application.view`. Every application/assignment ever recorded against this "
            + "vacancy (not filtered to only currently-active rows), paginated.")
    @Parameter(name = "vacancyId", description = "Vacancy id.")
    @GetMapping("/{vacancyId}/applications")
    @PreAuthorize("@authz.has('vacancy_application.view')")
    public ApiResponse<PageResponse<VacancyApplicationResponse>> listApplications(@PathVariable UUID vacancyId,
            Pageable pageable) {
        return ApiResponse.ok(mapPage(service.listApplications(vacancyId, pageable), AdminVacancyApplicationController::toResponse));
    }

    private static VacancyApplicationResponse toResponse(VacancyApplicationView view) {
        WorkerRef worker = new WorkerRef(view.workerId(), view.workerCode(), view.workerName());
        return new VacancyApplicationResponse(view.id(), view.vacancyId(), worker, view.status(), view.source(),
                view.assignedBy(), view.respondedAt(), view.assignmentEndedAt(), view.assignmentEndedReason(),
                view.assignmentEndedBy(), view.removalReason(), view.exitRating(), view.companyCaused(), view.createdAt());
    }

    /** No {@code PageResponse.map(...)} exists on purpose (it is a plain transport record, not a functor) - mirrors {@code AdminVacancyController}'s identical helper. */
    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
