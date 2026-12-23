package in.anytimework.atwbackend.uniform.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.CancelUniformOrderRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.PlaceUniformOrderRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformEligibilityResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderItemResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderLineRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderStatusHistoryResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderSummaryResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderWorkerAddressResponse;
import in.anytimework.atwbackend.uniform.application.PlaceUniformOrderCommand;
import in.anytimework.atwbackend.uniform.application.UniformEligibilityView;
import in.anytimework.atwbackend.uniform.application.UniformOrderDetailView;
import in.anytimework.atwbackend.uniform.application.UniformOrderSearchCriteria;
import in.anytimework.atwbackend.uniform.application.UniformOrderService;
import in.anytimework.atwbackend.uniform.application.UniformOrderSummaryView;
import in.anytimework.atwbackend.uniform.application.UniformOrderWorkerAddressView;
import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.UUID;

/**
 * Worker uniform-order eligibility and lifecycle (requirements #1-#9, #11). Admin-proxied this phase - the
 * admin places orders and records receipt on a worker's behalf (see the implementation plan); every
 * endpoint here is intentionally shaped so a future worker-portal controller could call the identical
 * {@code UniformOrderService} methods with zero business-logic rework.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/uniform")
@Tag(name = "Uniform - Orders", description = "Worker uniform-order eligibility, placement, and lifecycle (Ordered -> Approved -> Dispatched -> Received, or Cancelled).")
public class AdminUniformOrderController {

    private final UniformOrderService uniformOrderService;

    public AdminUniformOrderController(UniformOrderService uniformOrderService) {
        this.uniformOrderService = uniformOrderService;
    }

    @GetMapping("/workers/{workerId}/eligibility")
    @PreAuthorize("@authz.has('uniform_order.view')")
    @Operation(summary = "Get a worker's free-uniform progress", description = """
            Permission: `uniform_order.view`.

            Requirement #2's progress-tracker data: days worked so far, days required for the first free \
            uniform, whether it has unlocked, the unlock moment (if any), and this year's free-unit quota/\
            usage/remaining. Reusable as-is by a future worker-portal "3 more days worked -> uniform" nudge \
            card.""")
    public ApiResponse<UniformEligibilityResponse> eligibility(@PathVariable UUID workerId) {
        return ApiResponse.ok(toResponse(uniformOrderService.eligibility(workerId)));
    }

    @PostMapping("/workers/{workerId}/orders")
    @PreAuthorize("@authz.has('uniform_order.place')")
    @Operation(summary = "Place a uniform order on a worker's behalf", description = """
            Permission: `uniform_order.place`.

            Each line is priced from the current catalog and, up to the worker's remaining free-unit quota \
            this calendar year, marked free - a single requested line may be split across a free and a paid \
            portion. Rejected if the worker is not ACTIVE, or if any `uniformItemId` is unknown or not \
            currently ACTIVE. A paid order creates a wallet-stub transaction (requirement #9), charged at \
            placement.""")
    public ApiResponse<UniformOrderResponse> placeOrder(@PathVariable UUID workerId, @Valid @RequestBody PlaceUniformOrderRequest request) {
        PlaceUniformOrderCommand command = new PlaceUniformOrderCommand(workerId, request.lines().stream()
                .map(AdminUniformOrderController::toOrderLine).toList());
        return ApiResponse.ok(toResponse(uniformOrderService.placeOrder(command)));
    }

    @GetMapping("/orders")
    @PreAuthorize("@authz.has('uniform_order.view')")
    @Operation(summary = "List uniform orders", description = "Permission: `uniform_order.view`. "
            + "Across all workers unless `workerId` is given - the admin approval queue. "
            + "Allowed `sort` values: `orderedAt`, `status`, `totalAmount`, `createdAt`.")
    public ApiResponse<PageResponse<UniformOrderSummaryResponse>> list(
            @RequestParam(required = false) UUID workerId,
            @RequestParam(required = false) Set<UniformOrderStatus> statuses,
            @PageableDefault(sort = "orderedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<UniformOrderSummaryView> page = uniformOrderService.list(new UniformOrderSearchCriteria(workerId, statuses), pageable);
        return ApiResponse.ok(mapSummaryPage(page));
    }

    @GetMapping("/orders/{id}")
    @PreAuthorize("@authz.has('uniform_order.view')")
    @Operation(summary = "Get a uniform order by id", description = """
            Permission: `uniform_order.view`.

            Includes full line items, status history, and the worker's contact details, unlike the list \
            endpoint: `workerMobileNumber`, `workerEmail`, `workerCurrentAddress`, `workerPermanentAddress` \
            (city/state as names). These are read **live** from the worker's profile on every call, not \
            snapshotted when the order was placed - editing the worker's address changes what every one of \
            their orders shows. Each address is `null` when none of that type is on file; `workerEmail` is \
            `null` when the worker has none; all four are `null` if the worker has since been deleted. The \
            same fields appear on every endpoint here that returns a single order (place, approve, \
            dispatch, mark-received, cancel).""")
    public ApiResponse<UniformOrderResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(uniformOrderService.get(id)));
    }

    @PostMapping("/orders/{id}/approve")
    @PreAuthorize("@authz.has('uniform_order.approve')")
    @Operation(summary = "Approve a uniform order", description = "Permission: `uniform_order.approve`. "
            + "Only legal from `ORDERED`. ATW admin/admin staff only (requirement #6).")
    public ApiResponse<UniformOrderResponse> approve(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(uniformOrderService.approve(id)));
    }

    @PostMapping("/orders/{id}/dispatch")
    @PreAuthorize("@authz.has('uniform_order.dispatch')")
    @Operation(summary = "Mark a uniform order dispatched", description = "Permission: `uniform_order.dispatch`. Only legal from `APPROVED`.")
    public ApiResponse<UniformOrderResponse> dispatch(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(uniformOrderService.dispatch(id)));
    }

    @PostMapping("/orders/{id}/mark-received")
    @PreAuthorize("@authz.has('uniform_order.mark_received')")
    @Operation(summary = "Record the worker's confirmation of receipt", description = """
            Permission: `uniform_order.mark_received`.

            Only legal from `DISPATCHED`. Requirement #8: a worker self-confirmation, recorded by admin \
            this phase - never automatic delivery tracking.""")
    public ApiResponse<UniformOrderResponse> markReceived(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(uniformOrderService.markReceived(id)));
    }

    @PostMapping("/orders/{id}/cancel")
    @PreAuthorize("@authz.has('uniform_order.cancel')")
    @Operation(summary = "Cancel a uniform order", description = """
            Permission: `uniform_order.cancel`.

            Only legal from `ORDERED` or `APPROVED` - never after `DISPATCHED`. A paid order's wallet-stub \
            transaction moves to `REFUND_PENDING`; a free order's quota is simply no longer counted as used.""")
    public ApiResponse<UniformOrderResponse> cancel(@PathVariable UUID id, @Valid @RequestBody CancelUniformOrderRequest request) {
        return ApiResponse.ok(toResponse(uniformOrderService.cancel(id, request.reason())));
    }

    private static PlaceUniformOrderCommand.OrderLine toOrderLine(UniformOrderLineRequest line) {
        return new PlaceUniformOrderCommand.OrderLine(line.uniformItemId(), line.size(), line.quantity());
    }

    private static UniformEligibilityResponse toResponse(UniformEligibilityView view) {
        return new UniformEligibilityResponse(view.daysWorked(), view.daysRequiredForFirstFree(), view.firstFreeUnlocked(),
                view.firstEligibleAt(), view.freeUnitsPerYear(), view.freeUnitsUsedThisYear(), view.freeUnitsRemainingThisYear());
    }

    private static UniformOrderWorkerAddressResponse toResponse(UniformOrderWorkerAddressView view) {
        return view == null ? null
                : new UniformOrderWorkerAddressResponse(view.line1(), view.line2(), view.city(), view.state(), view.pincode());
    }

    private static UniformOrderResponse toResponse(UniformOrderDetailView view) {
        return new UniformOrderResponse(view.id(), view.workerId(), view.workerCode(), view.workerFullName(),
                view.workerMobileNumber(), view.workerEmail(), toResponse(view.workerCurrentAddress()),
                toResponse(view.workerPermanentAddress()), view.status(),
                view.totalAmount(), view.orderedAt(), view.placedByAdminId(), view.approvedByAdminId(), view.approvedAt(),
                view.dispatchedByAdminId(), view.dispatchedAt(), view.receivedRecordedByAdminId(), view.receivedAt(),
                view.cancelledByAdminId(), view.cancelledAt(), view.cancellationReason(),
                view.items().stream().map(i -> new UniformOrderItemResponse(i.id(), i.uniformItemId(), i.itemNameSnapshot(),
                        i.dressTypeNameSnapshot(), i.size(), i.quantity(), i.free(), i.unitPriceSnapshot(), i.lineTotal())).toList(),
                view.statusHistory().stream().map(h -> new UniformOrderStatusHistoryResponse(
                        h.fromStatus(), h.toStatus(), h.reason(), h.changedByAdminEmail(), h.changedAt())).toList());
    }

    private static UniformOrderSummaryResponse toSummaryResponse(UniformOrderSummaryView view) {
        return new UniformOrderSummaryResponse(view.id(), view.workerId(), view.workerCode(), view.workerFullName(),
                view.status(), view.totalAmount(), view.itemCount(), view.orderedAt(), view.approvedAt(),
                view.dispatchedAt(), view.receivedAt(), view.cancelledAt());
    }

    private static PageResponse<UniformOrderSummaryResponse> mapSummaryPage(PageResponse<UniformOrderSummaryView> page) {
        return new PageResponse<>(page.content().stream().map(AdminUniformOrderController::toSummaryResponse).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
