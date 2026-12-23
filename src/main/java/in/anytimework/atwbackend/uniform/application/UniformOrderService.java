package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.attendance.application.lookup.AttendanceLookupService;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.uniform.domain.DressType;
import in.anytimework.atwbackend.uniform.domain.DressTypeRepository;
import in.anytimework.atwbackend.uniform.domain.UniformItem;
import in.anytimework.atwbackend.uniform.domain.UniformItemRepository;
import in.anytimework.atwbackend.uniform.domain.UniformOrder;
import in.anytimework.atwbackend.uniform.domain.UniformOrderItem;
import in.anytimework.atwbackend.uniform.domain.UniformOrderItemRepository;
import in.anytimework.atwbackend.uniform.domain.UniformOrderPayment;
import in.anytimework.atwbackend.uniform.domain.UniformOrderPaymentRepository;
import in.anytimework.atwbackend.uniform.domain.UniformOrderRepository;
import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;
import in.anytimework.atwbackend.uniform.domain.UniformOrderStatusHistory;
import in.anytimework.atwbackend.uniform.domain.UniformOrderStatusHistoryRepository;
import in.anytimework.atwbackend.uniform.domain.UniformSetting;
import in.anytimework.atwbackend.uniform.domain.UniformSettingRepository;
import in.anytimework.atwbackend.uniform.domain.UniformSettingType;
import in.anytimework.atwbackend.uniform.domain.WorkerUniformEntitlement;
import in.anytimework.atwbackend.uniform.domain.WorkerUniformEntitlementRepository;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerAddressSummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerContactSummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Worker uniform-order eligibility and lifecycle (requirements #1-#9, #11). Admin-proxied this phase (no
 * worker-portal auth exists yet - see the implementation plan): every method here acts on a worker's
 * behalf, attributed to {@link CurrentAdmin}, mirroring {@code vacancy.application.VacancyService}'s own
 * convention of resolving the acting admin from its own injected {@code CurrentAdmin} rather than taking
 * an admin id as a parameter.
 *
 * <p><strong>Concurrency - the free-quota race.</strong> {@link #placeOrder} takes a pessimistic lock on
 * the worker's own {@link WorkerUniformEntitlement} row (one row per worker) before reading or granting
 * any free-unit quota. This is what prevents two simultaneous order-placement calls for the SAME worker
 * from both reading "1 credit remaining" and both granting it - it does NOT serialize different workers
 * against each other. The free-quota count itself is DERIVED ON READ
 * ({@code UniformOrderItemRepository#sumFreeUnitsForWorkerBetween}, excluding cancelled orders), never a
 * separately-stored mutable counter - this sidesteps the "aggregate recomputed from child rows needs more
 * than {@code @Version}" concurrency trap already documented in this codebase, and means cancelling a free
 * order automatically returns its quota with no separate refund bookkeeping.</p>
 */
@Service
public class UniformOrderService {

    private static final Set<String> ALLOWED_SORT = Set.of("orderedAt", "status", "totalAmount", "createdAt");

    private final UniformOrderRepository orders;
    private final UniformOrderItemRepository orderItems;
    private final UniformOrderStatusHistoryRepository statusHistories;
    private final UniformOrderPaymentRepository payments;
    private final WorkerUniformEntitlementRepository entitlements;
    private final UniformItemRepository uniformItems;
    private final DressTypeRepository dressTypes;
    private final UniformSettingRepository settings;
    private final WorkerLookupService workerLookup;
    private final VacancyAssignmentLookupService vacancyAssignmentLookup;
    private final AttendanceLookupService attendanceLookup;
    private final CurrentAdmin currentAdmin;
    private final Clock clock;

    UniformOrderService(UniformOrderRepository orders, UniformOrderItemRepository orderItems,
                        UniformOrderStatusHistoryRepository statusHistories, UniformOrderPaymentRepository payments,
                        WorkerUniformEntitlementRepository entitlements, UniformItemRepository uniformItems,
                        DressTypeRepository dressTypes, UniformSettingRepository settings, WorkerLookupService workerLookup,
                        VacancyAssignmentLookupService vacancyAssignmentLookup, AttendanceLookupService attendanceLookup,
                        CurrentAdmin currentAdmin, Clock clock) {
        this.orders = orders;
        this.orderItems = orderItems;
        this.statusHistories = statusHistories;
        this.payments = payments;
        this.entitlements = entitlements;
        this.uniformItems = uniformItems;
        this.dressTypes = dressTypes;
        this.settings = settings;
        this.workerLookup = workerLookup;
        this.vacancyAssignmentLookup = vacancyAssignmentLookup;
        this.attendanceLookup = attendanceLookup;
        this.currentAdmin = currentAdmin;
        this.clock = clock;
    }

    /**
     * The worker's own progress-tracker data (requirement #2). A GET with a small, deliberate side
     * effect: the SAME lazy "has this worker just crossed the days-worked threshold" check
     * {@link #placeOrder} performs also runs here, under the same entitlement-row lock, so an admin
     * checking a worker's progress (the realistic "detection moment" in this admin-proxied phase, with no
     * worker app surface to notice it another way yet) correctly persists {@code firstEligibleAt} even if
     * no order is ever placed. Calling this twice in a row is idempotent/safe in practice.
     */
    @Transactional
    public UniformEligibilityView eligibility(UUID workerId) {
        if (!workerLookup.exists(workerId)) {
            throw new ResourceNotFoundException("Worker not found");
        }
        LocalDate today = LocalDate.now(clock);
        int minDays = currentSettingValue(UniformSettingType.MIN_DAYS_WORKED_FOR_FIRST_FREE, today);
        int freeUnitsPerYear = currentSettingValue(UniformSettingType.FREE_UNITS_PER_YEAR, today);

        WorkerUniformEntitlement entitlement = getOrCreateEntitlementLocked(workerId);
        long daysWorked = countDaysWorked(workerId);
        maybeUnlockFirstFree(entitlement, daysWorked, minDays, clock.instant());

        long usedThisYear = freeUnitsUsedInYear(workerId, clock.instant());
        long remainingThisYear = Math.max(0, freeUnitsPerYear - usedThisYear);

        return new UniformEligibilityView(daysWorked, minDays, entitlement.isFirstEligibleSet(),
                entitlement.getFirstEligibleAt(), freeUnitsPerYear, usedThisYear, remainingThisYear);
    }

    /**
     * Places an order on a worker's behalf (requirement #3). See this class's own Javadoc for the
     * free-quota concurrency reasoning. Splits a requested line across free/paid as needed (never leaves
     * a single persisted row ambiguous about which it is), snapshots the catalog's current name/price onto
     * each line, and - only for a paid order (see {@link UniformOrder#isPaid}) - creates the wallet-stub
     * {@link UniformOrderPayment} row (requirement #9).
     */
    @Transactional
    public UniformOrderDetailView placeOrder(PlaceUniformOrderCommand command) {
        if (command.lines() == null || command.lines().isEmpty()) {
            throw new BusinessRuleException("An order must contain at least one line item.");
        }
        if (!workerLookup.isActive(command.workerId())) {
            throw new BusinessRuleException("Cannot place a uniform order for a worker who is not ACTIVE.");
        }

        LocalDate today = LocalDate.now(clock);
        Instant now = clock.instant();
        WorkerUniformEntitlement entitlement = getOrCreateEntitlementLocked(command.workerId());
        int minDays = currentSettingValue(UniformSettingType.MIN_DAYS_WORKED_FOR_FIRST_FREE, today);
        maybeUnlockFirstFree(entitlement, countDaysWorked(command.workerId()), minDays, now);

        int freeUnitsPerYear = currentSettingValue(UniformSettingType.FREE_UNITS_PER_YEAR, today);
        long remainingFree = Math.max(0, freeUnitsPerYear - freeUnitsUsedInYear(command.workerId(), now));

        record PendingLine(UniformItem catalogItem, DressType dressType, String size, int freeQuantity, int paidQuantity) {
        }
        List<PendingLine> pendingLines = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;
        for (PlaceUniformOrderCommand.OrderLine line : command.lines()) {
            if (line.quantity() == null || line.quantity() <= 0) {
                throw new BusinessRuleException("Line item quantity must be greater than zero.");
            }
            UniformItem catalogItem = uniformItems.findById(line.uniformItemId())
                    .orElseThrow(() -> new ResourceNotFoundException("Uniform catalog item not found: " + line.uniformItemId()));
            if (catalogItem.getStatus() != ActiveStatus.ACTIVE) {
                throw new BusinessRuleException("Catalog item '" + catalogItem.getName() + "' is not currently available to order.");
            }
            DressType dressType = dressTypes.findById(catalogItem.getDressTypeId())
                    .orElseThrow(() -> new IllegalStateException(
                            "UniformItem " + catalogItem.getId() + " references a missing DressType " + catalogItem.getDressTypeId()));

            int freeQuantity = (int) Math.min(line.quantity(), remainingFree);
            int paidQuantity = line.quantity() - freeQuantity;
            remainingFree -= freeQuantity;

            pendingLines.add(new PendingLine(catalogItem, dressType, line.size(), freeQuantity, paidQuantity));
            if (paidQuantity > 0) {
                totalAmount = totalAmount.add(catalogItem.getPrice().multiply(BigDecimal.valueOf(paidQuantity)));
            }
        }

        UUID adminId = currentAdmin.id().orElse(null);
        UniformOrder order = orders.save(new UniformOrder(command.workerId(), totalAmount, now, adminId));
        for (PendingLine pending : pendingLines) {
            if (pending.freeQuantity() > 0) {
                orderItems.save(newOrderItem(order.getId(), pending.catalogItem(), pending.dressType(), pending.size(), pending.freeQuantity(), true));
            }
            if (pending.paidQuantity() > 0) {
                orderItems.save(newOrderItem(order.getId(), pending.catalogItem(), pending.dressType(), pending.size(), pending.paidQuantity(), false));
            }
        }
        appendHistory(order.getId(), null, UniformOrderStatus.ORDERED, null);

        if (order.isPaid()) {
            payments.save(new UniformOrderPayment(order.getId(), order.getTotalAmount()));
        }
        return getDetail(order.getId());
    }

    @Transactional
    public UniformOrderDetailView approve(UUID orderId) {
        UniformOrder order = findForUpdateOrThrow(orderId);
        if (order.getStatus() != UniformOrderStatus.ORDERED) {
            throw new BusinessRuleException("Only an ORDERED uniform order can be approved; this order is " + order.getStatus() + ".");
        }
        order.approve(currentAdmin.id().orElse(null), clock.instant());
        orders.save(order);
        appendHistory(order.getId(), UniformOrderStatus.ORDERED, UniformOrderStatus.APPROVED, null);
        return getDetail(order.getId());
    }

    @Transactional
    public UniformOrderDetailView dispatch(UUID orderId) {
        UniformOrder order = findForUpdateOrThrow(orderId);
        if (order.getStatus() != UniformOrderStatus.APPROVED) {
            throw new BusinessRuleException("Only an APPROVED uniform order can be dispatched; this order is " + order.getStatus() + ".");
        }
        order.dispatch(currentAdmin.id().orElse(null), clock.instant());
        orders.save(order);
        appendHistory(order.getId(), UniformOrderStatus.APPROVED, UniformOrderStatus.DISPATCHED, null);
        return getDetail(order.getId());
    }

    /** Admin-recorded self-confirmation of receipt (requirement #8) - never automatic delivery tracking. */
    @Transactional
    public UniformOrderDetailView markReceived(UUID orderId) {
        UniformOrder order = findForUpdateOrThrow(orderId);
        if (order.getStatus() != UniformOrderStatus.DISPATCHED) {
            throw new BusinessRuleException("Only a DISPATCHED uniform order can be marked received; this order is " + order.getStatus() + ".");
        }
        order.markReceived(currentAdmin.id().orElse(null), clock.instant());
        orders.save(order);
        appendHistory(order.getId(), UniformOrderStatus.DISPATCHED, UniformOrderStatus.RECEIVED, null);
        return getDetail(order.getId());
    }

    /**
     * Cancels an order (only legal from {@code ORDERED}/{@code APPROVED} - see {@link UniformOrderStatus}).
     * For a paid order, moves its {@link UniformOrderPayment} to {@code REFUND_PENDING} (requirement #3's
     * "auto-refund on cancel" decision; see that entity's own Javadoc for why this never jumps straight to
     * {@code REFUNDED}). For a free order, cancelling needs no refund bookkeeping at all - its free units
     * simply stop being counted by {@link UniformOrderItemRepository#sumFreeUnitsForWorkerBetween}.
     */
    @Transactional
    public UniformOrderDetailView cancel(UUID orderId, String reason) {
        UniformOrder order = findForUpdateOrThrow(orderId);
        if (order.getStatus() != UniformOrderStatus.ORDERED && order.getStatus() != UniformOrderStatus.APPROVED) {
            throw new BusinessRuleException("Only an ORDERED or APPROVED uniform order can be cancelled; this order is " + order.getStatus() + ".");
        }
        UniformOrderStatus from = order.getStatus();
        order.cancel(currentAdmin.id().orElse(null), clock.instant(), reason);
        orders.save(order);
        appendHistory(order.getId(), from, UniformOrderStatus.CANCELLED, reason);

        if (order.isPaid()) {
            payments.findByOrderId(order.getId()).ifPresent(payment -> {
                payment.markRefundPending();
                payments.save(payment);
            });
        }
        return getDetail(order.getId());
    }

    @Transactional(readOnly = true)
    public PageResponse<UniformOrderSummaryView> list(UniformOrderSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<UniformOrder>> predicates = new ArrayList<>();
        if (criteria.workerId() != null) {
            predicates.add(UniformOrderSpecifications.hasWorkerId(criteria.workerId()));
        }
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(UniformOrderSpecifications.hasStatuses(criteria.statuses()));
        }
        Page<UniformOrder> page = orders.findAll(Specifications.allOf(predicates), pageable);

        Set<UUID> orderIds = page.getContent().stream().map(UniformOrder::getId).collect(Collectors.toSet());
        Map<UUID, Integer> itemCountByOrderId = orderIds.isEmpty() ? Map.of()
                : orderItems.findByOrderIdIn(orderIds).stream()
                        .collect(Collectors.groupingBy(UniformOrderItem::getOrderId, Collectors.summingInt(UniformOrderItem::getQuantity)));

        Set<UUID> workerIds = page.getContent().stream().map(UniformOrder::getWorkerId).collect(Collectors.toSet());
        Map<UUID, WorkerSummary> workersById = workerLookup.getAll(workerIds);

        return PageResponse.from(page.map(order -> {
            WorkerSummary worker = workersById.get(order.getWorkerId());
            return new UniformOrderSummaryView(order.getId(), order.getWorkerId(),
                    worker != null ? worker.workerCode() : null, worker != null ? worker.fullName() : null,
                    order.getStatus(), order.getTotalAmount(), itemCountByOrderId.getOrDefault(order.getId(), 0),
                    order.getOrderedAt(), order.getApprovedAt(), order.getDispatchedAt(), order.getReceivedAt(), order.getCancelledAt());
        }));
    }

    @Transactional(readOnly = true)
    public UniformOrderDetailView get(UUID id) {
        return getDetail(id);
    }

    private UniformOrderDetailView getDetail(UUID id) {
        UniformOrder order = orders.findById(id).orElseThrow(() -> new ResourceNotFoundException("Uniform order not found"));
        List<UniformOrderItemView> items = orderItems.findByOrderId(id).stream()
                .map(item -> new UniformOrderItemView(item.getId(), item.getUniformItemId(), item.getItemNameSnapshot(),
                        item.getDressTypeNameSnapshot(), item.getSize(), item.getQuantity(), item.isFree(),
                        item.getUnitPriceSnapshot(), item.getLineTotal()))
                .toList();
        List<UniformOrderStatusHistoryView> history = statusHistories.findByOrderIdOrderByCreatedAtDesc(id).stream()
                .map(h -> new UniformOrderStatusHistoryView(h.getFromStatus(), h.getToStatus(), h.getReason(), h.getChangedByAdminEmail(), h.getCreatedAt()))
                .toList();
        WorkerSummary worker = workerLookup.exists(order.getWorkerId()) ? workerLookup.get(order.getWorkerId()) : null;
        WorkerContactSummary contact = workerLookup.contactDetail(order.getWorkerId()).orElse(null);
        return new UniformOrderDetailView(order.getId(), order.getWorkerId(), worker != null ? worker.workerCode() : null,
                worker != null ? worker.fullName() : null,
                contact != null ? contact.mobileNumber() : null, contact != null ? contact.email() : null,
                contact != null ? toAddressView(contact.currentAddress()) : null,
                contact != null ? toAddressView(contact.permanentAddress()) : null,
                order.getStatus(), order.getTotalAmount(), order.getOrderedAt(),
                order.getPlacedByAdminId(), order.getApprovedByAdminId(), order.getApprovedAt(), order.getDispatchedByAdminId(),
                order.getDispatchedAt(), order.getReceivedRecordedByAdminId(), order.getReceivedAt(), order.getCancelledByAdminId(),
                order.getCancelledAt(), order.getCancellationReason(), items, history);
    }

    private static UniformOrderWorkerAddressView toAddressView(WorkerAddressSummary address) {
        return address == null ? null
                : new UniformOrderWorkerAddressView(address.line1(), address.line2(), address.city(), address.state(), address.pincode());
    }

    private WorkerUniformEntitlement getOrCreateEntitlementLocked(UUID workerId) {
        return entitlements.findByWorkerIdForUpdate(workerId)
                .orElseGet(() -> entitlements.save(new WorkerUniformEntitlement(workerId)));
    }

    private long countDaysWorked(UUID workerId) {
        List<UUID> applicationIds = vacancyAssignmentLookup.applicationIdsForWorker(workerId);
        return attendanceLookup.countDistinctWorkedDays(applicationIds);
    }

    private void maybeUnlockFirstFree(WorkerUniformEntitlement entitlement, long daysWorked, int minDays, Instant now) {
        if (!entitlement.isFirstEligibleSet() && daysWorked >= minDays) {
            entitlement.markFirstEligible(now);
            entitlements.save(entitlement);
        }
    }

    private long freeUnitsUsedInYear(UUID workerId, Instant asOf) {
        ZonedDateTime zonedAsOf = asOf.atZone(clock.getZone());
        Instant yearStart = ZonedDateTime.of(zonedAsOf.getYear(), 1, 1, 0, 0, 0, 0, clock.getZone()).toInstant();
        Instant yearEnd = ZonedDateTime.of(zonedAsOf.getYear() + 1, 1, 1, 0, 0, 0, 0, clock.getZone()).toInstant();
        return orderItems.sumFreeUnitsForWorkerBetween(workerId, UniformOrderStatus.CANCELLED, yearStart, yearEnd);
    }

    /** No row found is a configuration bug (V60 seeds both types) - same "should never happen, fail loudly" precedent {@code VacancyAssignmentLookupServiceImpl#findOwningVacancyOrThrow} already sets for this codebase. */
    private int currentSettingValue(UniformSettingType type, LocalDate asOf) {
        return settings.findFirstBySettingTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(type, ActiveStatus.ACTIVE, asOf)
                .map(UniformSetting::getSettingValue)
                .orElseThrow(() -> new IllegalStateException("No active " + type + " uniform setting is configured effective on or before " + asOf + "."));
    }

    private UniformOrderItem newOrderItem(UUID orderId, UniformItem catalogItem, DressType dressType, String size, int quantity, boolean free) {
        BigDecimal unitPrice = catalogItem.getPrice();
        BigDecimal lineTotal = free ? BigDecimal.ZERO : unitPrice.multiply(BigDecimal.valueOf(quantity));
        return new UniformOrderItem(orderId, catalogItem.getId(), catalogItem.getName(), dressType.getName(), size, quantity, free, unitPrice, lineTotal);
    }

    private void appendHistory(UUID orderId, UniformOrderStatus from, UniformOrderStatus to, String reason) {
        statusHistories.save(new UniformOrderStatusHistory(orderId, from, to, reason,
                currentAdmin.id().orElse(null), currentAdmin.email().orElse(null)));
    }

    private UniformOrder findForUpdateOrThrow(UUID id) {
        return orders.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Uniform order not found"));
    }
}
