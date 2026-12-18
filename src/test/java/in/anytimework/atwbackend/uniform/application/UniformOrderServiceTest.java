package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.attendance.application.lookup.AttendanceLookupService;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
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
import in.anytimework.atwbackend.uniform.domain.UniformOrderPaymentStatus;
import in.anytimework.atwbackend.uniform.domain.UniformOrderRepository;
import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;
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
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link UniformOrderService} - the business-logic core of
 * the uniform module. Weighted toward the free-quota concurrency/split arithmetic, the IST calendar-year
 * boundary (a previously-corrected UTC-vs-IST bug elsewhere in this codebase), the lazy eligibility-unlock
 * side effect, catalog snapshot stability, and every status-transition guard clause.
 */
class UniformOrderServiceTest {

    private final UniformOrderRepository orders = mock(UniformOrderRepository.class);
    private final UniformOrderItemRepository orderItems = mock(UniformOrderItemRepository.class);
    private final UniformOrderStatusHistoryRepository statusHistories = mock(UniformOrderStatusHistoryRepository.class);
    private final UniformOrderPaymentRepository payments = mock(UniformOrderPaymentRepository.class);
    private final WorkerUniformEntitlementRepository entitlements = mock(WorkerUniformEntitlementRepository.class);
    private final UniformItemRepository uniformItems = mock(UniformItemRepository.class);
    private final DressTypeRepository dressTypes = mock(DressTypeRepository.class);
    private final UniformSettingRepository settings = mock(UniformSettingRepository.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final VacancyAssignmentLookupService vacancyAssignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final AttendanceLookupService attendanceLookup = mock(AttendanceLookupService.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneId.of("Asia/Kolkata"));

    private final UUID workerId = UUID.randomUUID();
    private final UUID dressTypeId = UUID.randomUUID();
    private final UUID uniformItemId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();

    /** In-memory stand-ins so a saved order/item is findable again afterward - plain Mockito mocks don't do this on their own. */
    private final Map<UUID, UniformOrder> orderStore = new HashMap<>();
    private final Map<UUID, List<UniformOrderItem>> orderItemStore = new HashMap<>();

    private UniformOrderService service() {
        return new UniformOrderService(orders, orderItems, statusHistories, payments, entitlements, uniformItems,
                dressTypes, settings, workerLookup, vacancyAssignmentLookup, attendanceLookup, currentAdmin, clock);
    }

    @BeforeEach
    void commonStubs() {
        when(currentAdmin.id()).thenReturn(Optional.of(adminId));
        when(currentAdmin.email()).thenReturn(Optional.of("admin@anytimework.in"));

        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.exists(workerId)).thenReturn(true);
        when(workerLookup.get(workerId)).thenReturn(new WorkerSummary(workerId, "W-001", "Test Worker", WorkerStatus.ACTIVE));

        stubSettings(7, 2);

        when(orders.save(any())).thenAnswer(inv -> {
            UniformOrder order = inv.getArgument(0);
            if (order.getId() == null) {
                ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
            }
            orderStore.put(order.getId(), order);
            return order;
        });
        when(orders.findById(any())).thenAnswer(inv -> Optional.ofNullable(orderStore.get(inv.getArgument(0))));
        when(orders.findByIdForUpdate(any())).thenAnswer(inv -> Optional.ofNullable(orderStore.get(inv.getArgument(0))));

        when(orderItems.save(any())).thenAnswer(inv -> {
            UniformOrderItem item = inv.getArgument(0);
            if (item.getId() == null) {
                ReflectionTestUtils.setField(item, "id", UUID.randomUUID());
            }
            orderItemStore.computeIfAbsent(item.getOrderId(), k -> new ArrayList<>()).add(item);
            return item;
        });
        when(orderItems.findByOrderId(any())).thenAnswer(inv -> orderItemStore.getOrDefault(inv.getArgument(0), List.of()));

        when(statusHistories.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(statusHistories.findByOrderIdOrderByCreatedAtDesc(any())).thenReturn(List.of());

        when(payments.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(entitlements.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // ---------------------------------------------------------------- fixtures

    private void stubSettings(int minDays, int freeUnitsPerYear) {
        when(settings.findFirstBySettingTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(UniformSettingType.MIN_DAYS_WORKED_FOR_FIRST_FREE), eq(ActiveStatus.ACTIVE), any()))
                .thenReturn(Optional.of(new UniformSetting(UniformSettingType.MIN_DAYS_WORKED_FOR_FIRST_FREE, minDays, LocalDate.of(2026, 1, 1))));
        when(settings.findFirstBySettingTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(UniformSettingType.FREE_UNITS_PER_YEAR), eq(ActiveStatus.ACTIVE), any()))
                .thenReturn(Optional.of(new UniformSetting(UniformSettingType.FREE_UNITS_PER_YEAR, freeUnitsPerYear, LocalDate.of(2026, 1, 1))));
    }

    private UniformItem stubCatalogItem(BigDecimal price) {
        UniformItem item = new UniformItem("Half Sleeve Shirt", dressTypeId, price);
        ReflectionTestUtils.setField(item, "id", uniformItemId);
        when(uniformItems.findById(uniformItemId)).thenReturn(Optional.of(item));
        when(dressTypes.findById(dressTypeId)).thenReturn(Optional.of(new DressType("Shirt")));
        return item;
    }

    private void stubFreeUnitsUsedThisYear(long used) {
        when(orderItems.sumFreeUnitsForWorkerBetween(eq(workerId), eq(UniformOrderStatus.CANCELLED), any(), any())).thenReturn(used);
    }

    private void stubDaysWorked(long days) {
        List<UUID> applicationIds = List.of(UUID.randomUUID());
        when(vacancyAssignmentLookup.applicationIdsForWorker(workerId)).thenReturn(applicationIds);
        when(attendanceLookup.countDistinctWorkedDays(applicationIds)).thenReturn(days);
    }

    private PlaceUniformOrderCommand orderCommand(int quantity) {
        return new PlaceUniformOrderCommand(workerId, List.of(new PlaceUniformOrderCommand.OrderLine(uniformItemId, "L", quantity)));
    }

    private UniformOrder orderInStatus(UniformOrderStatus status, UUID orderId) {
        UniformOrder order = new UniformOrder(workerId, BigDecimal.ZERO, clock.instant(), adminId);
        ReflectionTestUtils.setField(order, "id", orderId);
        switch (status) {
            case ORDERED -> { }
            case APPROVED -> order.approve(adminId, clock.instant());
            case DISPATCHED -> {
                order.approve(adminId, clock.instant());
                order.dispatch(adminId, clock.instant());
            }
            case RECEIVED -> {
                order.approve(adminId, clock.instant());
                order.dispatch(adminId, clock.instant());
                order.markReceived(adminId, clock.instant());
            }
            case CANCELLED -> order.cancel(adminId, clock.instant(), "test");
        }
        return order;
    }

    // ---------------------------------------------------------------- placeOrder: input validation

    @Test
    void placeOrder_rejectsNullOrEmptyLines() {
        assertThatThrownBy(() -> service().placeOrder(new PlaceUniformOrderCommand(workerId, null)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service().placeOrder(new PlaceUniformOrderCommand(workerId, List.of())))
                .isInstanceOf(BusinessRuleException.class);
        verify(orders, never()).save(any());
    }

    @Test
    void placeOrder_rejectsNonActiveWorker() {
        when(workerLookup.isActive(workerId)).thenReturn(false);

        assertThatThrownBy(() -> service().placeOrder(orderCommand(1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("ACTIVE");
        verify(orders, never()).save(any());
    }

    @Test
    void placeOrder_rejectsZeroQuantity() {
        PlaceUniformOrderCommand command = new PlaceUniformOrderCommand(workerId,
                List.of(new PlaceUniformOrderCommand.OrderLine(uniformItemId, "L", 0)));

        assertThatThrownBy(() -> service().placeOrder(command))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("greater than zero");
    }

    @Test
    void placeOrder_rejectsUnknownCatalogItem() {
        when(uniformItems.findById(uniformItemId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().placeOrder(orderCommand(1)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void placeOrder_rejectsInactiveCatalogItem() {
        UniformItem item = stubCatalogItem(new BigDecimal("100.00"));
        item.deactivate();

        assertThatThrownBy(() -> service().placeOrder(orderCommand(1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not currently available");
        verify(orders, never()).save(any());
    }

    // ---------------------------------------------------------------- placeOrder: free-quota split arithmetic

    @Test
    void placeOrder_fullyWithinFreeQuota_createsNoPaymentRow() {
        stubCatalogItem(new BigDecimal("50.00"));
        // freeUnitsUsedThisYear defaults to 0 (unstubbed primitive long); freeUnitsPerYear=2 from commonStubs.

        UniformOrderDetailView result = service().placeOrder(orderCommand(2));

        assertThat(result.totalAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        ArgumentCaptor<UniformOrderItem> captor = ArgumentCaptor.forClass(UniformOrderItem.class);
        verify(orderItems, times(1)).save(captor.capture());
        assertThat(captor.getValue().isFree()).isTrue();
        assertThat(captor.getValue().getQuantity()).isEqualTo(2);
        verify(payments, never()).save(any());
    }

    @Test
    void placeOrder_quotaPartiallyCoversLine_splitsIntoFreeAndPaidRows() {
        stubCatalogItem(new BigDecimal("100.00"));
        // remainingFree = 2 (default quota, nothing used yet); requesting 5 -> free=2, paid=3.

        UniformOrderDetailView result = service().placeOrder(orderCommand(5));

        assertThat(result.totalAmount()).isEqualByComparingTo("300.00");
        ArgumentCaptor<UniformOrderItem> captor = ArgumentCaptor.forClass(UniformOrderItem.class);
        verify(orderItems, times(2)).save(captor.capture());
        List<UniformOrderItem> saved = captor.getAllValues();
        UniformOrderItem freeRow = saved.stream().filter(UniformOrderItem::isFree).findFirst().orElseThrow();
        UniformOrderItem paidRow = saved.stream().filter(i -> !i.isFree()).findFirst().orElseThrow();
        assertThat(freeRow.getQuantity()).isEqualTo(2);
        assertThat(freeRow.getLineTotal()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(paidRow.getQuantity()).isEqualTo(3);
        assertThat(paidRow.getLineTotal()).isEqualByComparingTo("300.00");
        verify(payments).save(any());
    }

    @Test
    void placeOrder_quotaFullyExhausted_entireLineIsPaid() {
        stubCatalogItem(new BigDecimal("50.00"));
        stubFreeUnitsUsedThisYear(2); // freeUnitsPerYear=2 from commonStubs -> remainingFree = 0

        UniformOrderDetailView result = service().placeOrder(orderCommand(1));

        assertThat(result.totalAmount()).isEqualByComparingTo("50.00");
        ArgumentCaptor<UniformOrderItem> captor = ArgumentCaptor.forClass(UniformOrderItem.class);
        verify(orderItems, times(1)).save(captor.capture());
        assertThat(captor.getValue().isFree()).isFalse();
        assertThat(captor.getValue().getQuantity()).isEqualTo(1);
        assertThat(captor.getValue().getLineTotal()).isEqualByComparingTo("50.00");
        verify(payments).save(any());
    }

    @Test
    void placeOrder_snapshotsCatalogNameAndPriceAtOrderTime_unaffectedByLaterCatalogChange() {
        UniformItem item = stubCatalogItem(new BigDecimal("250.00"));

        service().placeOrder(orderCommand(1));

        ArgumentCaptor<UniformOrderItem> captor = ArgumentCaptor.forClass(UniformOrderItem.class);
        verify(orderItems).save(captor.capture());
        UniformOrderItem saved = captor.getValue();
        assertThat(saved.getItemNameSnapshot()).isEqualTo("Half Sleeve Shirt");
        assertThat(saved.getDressTypeNameSnapshot()).isEqualTo("Shirt");
        assertThat(saved.getUnitPriceSnapshot()).isEqualByComparingTo("250.00");

        item.update("Renamed Item", dressTypeId, new BigDecimal("999.00"));

        assertThat(saved.getItemNameSnapshot()).isEqualTo("Half Sleeve Shirt");
        assertThat(saved.getUnitPriceSnapshot()).isEqualByComparingTo("250.00");
    }

    @Test
    void freeUnitsUsedInYear_usesIstCalendarYearBoundaries_notUtc() {
        stubCatalogItem(new BigDecimal("100.00"));

        service().placeOrder(orderCommand(1));

        ArgumentCaptor<Instant> periodStart = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> periodEnd = ArgumentCaptor.forClass(Instant.class);
        verify(orderItems).sumFreeUnitsForWorkerBetween(eq(workerId), eq(UniformOrderStatus.CANCELLED), periodStart.capture(), periodEnd.capture());

        // clock.instant() is 2026-06-15T10:00:00Z = 2026-06-15T15:30 IST, so the IST calendar year is
        // 2026-01-01T00:00 IST .. 2027-01-01T00:00 IST - NOT the naive UTC "2026-01-01T00:00:00Z" boundary.
        assertThat(periodStart.getValue()).isEqualTo(Instant.parse("2025-12-31T18:30:00Z"));
        assertThat(periodEnd.getValue()).isEqualTo(Instant.parse("2026-12-31T18:30:00Z"));
    }

    // ---------------------------------------------------------------- eligibility: lazy unlock

    @Test
    void eligibility_unknownWorker_throwsResourceNotFound() {
        when(workerLookup.exists(workerId)).thenReturn(false);

        assertThatThrownBy(() -> service().eligibility(workerId)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void eligibility_withNoConfiguredSetting_failsLoudlyNotSilently() {
        when(settings.findFirstBySettingTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(any(), any(), any()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().eligibility(workerId)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void eligibility_belowThreshold_staysLocked() {
        stubDaysWorked(3);

        UniformEligibilityView view = service().eligibility(workerId);

        assertThat(view.daysWorked()).isEqualTo(3);
        assertThat(view.daysRequiredForFirstFree()).isEqualTo(7);
        assertThat(view.firstFreeUnlocked()).isFalse();
        assertThat(view.firstEligibleAt()).isNull();
    }

    @Test
    void eligibility_crossingThreshold_unlocksAndPersists() {
        stubDaysWorked(7);

        UniformEligibilityView view = service().eligibility(workerId);

        assertThat(view.firstFreeUnlocked()).isTrue();
        assertThat(view.firstEligibleAt()).isEqualTo(clock.instant());
        verify(entitlements, atLeastOnce()).save(any());
    }

    @Test
    void eligibility_alreadyUnlocked_isIdempotentAndKeepsOriginalMoment() {
        stubDaysWorked(30);
        Instant earlier = Instant.parse("2026-01-10T00:00:00Z");
        WorkerUniformEntitlement existing = new WorkerUniformEntitlement(workerId);
        existing.markFirstEligible(earlier);
        when(entitlements.findByWorkerIdForUpdate(workerId)).thenReturn(Optional.of(existing));

        UniformEligibilityView view = service().eligibility(workerId);

        assertThat(view.firstEligibleAt()).isEqualTo(earlier);
    }

    // ---------------------------------------------------------------- get: worker contact details

    @Test
    void get_includesWorkerMobileEmailAndBothAddresses() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.ORDERED, orderId));
        when(workerLookup.contactDetail(workerId)).thenReturn(Optional.of(new WorkerContactSummary("9876543210", "worker@example.com",
                new WorkerAddressSummary("Worker Hostel", "Sector 18", "Gurugram", "Haryana", "122001"),
                new WorkerAddressSummary("12 Home Street", null, "Lucknow", "Uttar Pradesh", "226001"))));

        UniformOrderDetailView result = service().get(orderId);

        assertThat(result.workerMobileNumber()).isEqualTo("9876543210");
        assertThat(result.workerEmail()).isEqualTo("worker@example.com");
        assertThat(result.workerCurrentAddress())
                .isEqualTo(new UniformOrderWorkerAddressView("Worker Hostel", "Sector 18", "Gurugram", "Haryana", "122001"));
        assertThat(result.workerPermanentAddress())
                .isEqualTo(new UniformOrderWorkerAddressView("12 Home Street", null, "Lucknow", "Uttar Pradesh", "226001"));
    }

    @Test
    void get_addressNull_whenWorkerHasNoAddressOfThatType() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.ORDERED, orderId));
        when(workerLookup.contactDetail(workerId)).thenReturn(Optional.of(new WorkerContactSummary("9876543210", null,
                new WorkerAddressSummary("Worker Hostel", null, "Gurugram", "Haryana", "122001"), null)));

        UniformOrderDetailView result = service().get(orderId);

        assertThat(result.workerEmail()).isNull();
        assertThat(result.workerCurrentAddress()).isNotNull();
        assertThat(result.workerPermanentAddress()).isNull();
    }

    @Test
    void get_allContactFieldsNull_whenWorkerNoLongerFound_orderStillReturned() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.ORDERED, orderId));
        when(workerLookup.contactDetail(workerId)).thenReturn(Optional.empty());

        UniformOrderDetailView result = service().get(orderId);

        assertThat(result.id()).isEqualTo(orderId);
        assertThat(result.workerMobileNumber()).isNull();
        assertThat(result.workerEmail()).isNull();
        assertThat(result.workerCurrentAddress()).isNull();
        assertThat(result.workerPermanentAddress()).isNull();
    }

    // ---------------------------------------------------------------- status transitions

    @Test
    void approve_fromOrdered_succeeds() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.ORDERED, orderId));

        UniformOrderDetailView result = service().approve(orderId);

        assertThat(result.status()).isEqualTo(UniformOrderStatus.APPROVED);
        verify(statusHistories).save(any());
    }

    @Test
    void approve_fromNonOrdered_throws() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.APPROVED, orderId));

        assertThatThrownBy(() -> service().approve(orderId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("ORDERED");
        verify(statusHistories, never()).save(any());
    }

    @Test
    void dispatch_fromApproved_succeeds() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.APPROVED, orderId));

        UniformOrderDetailView result = service().dispatch(orderId);

        assertThat(result.status()).isEqualTo(UniformOrderStatus.DISPATCHED);
    }

    @Test
    void dispatch_fromOrdered_throws() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.ORDERED, orderId));

        assertThatThrownBy(() -> service().dispatch(orderId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("APPROVED");
    }

    @Test
    void markReceived_fromDispatched_succeeds() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.DISPATCHED, orderId));

        UniformOrderDetailView result = service().markReceived(orderId);

        assertThat(result.status()).isEqualTo(UniformOrderStatus.RECEIVED);
    }

    @Test
    void markReceived_fromApproved_throws() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.APPROVED, orderId));

        assertThatThrownBy(() -> service().markReceived(orderId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("DISPATCHED");
    }

    @Test
    void cancel_fromOrdered_succeeds() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.ORDERED, orderId));

        UniformOrderDetailView result = service().cancel(orderId, "Worker changed mind");

        assertThat(result.status()).isEqualTo(UniformOrderStatus.CANCELLED);
        assertThat(result.cancellationReason()).isEqualTo("Worker changed mind");
    }

    @Test
    void cancel_fromApproved_succeeds() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.APPROVED, orderId));

        UniformOrderDetailView result = service().cancel(orderId, "Admin error");

        assertThat(result.status()).isEqualTo(UniformOrderStatus.CANCELLED);
    }

    @Test
    void cancel_fromDispatched_throws() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.DISPATCHED, orderId));

        assertThatThrownBy(() -> service().cancel(orderId, "too late"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("ORDERED or APPROVED");
    }

    @Test
    void cancel_fromReceived_throws() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.RECEIVED, orderId));

        assertThatThrownBy(() -> service().cancel(orderId, "too late")).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void cancel_paidOrder_movesPaymentToRefundPending() {
        UUID orderId = UUID.randomUUID();
        UniformOrder order = orderInStatus(UniformOrderStatus.ORDERED, orderId);
        ReflectionTestUtils.setField(order, "totalAmount", new BigDecimal("250.00"));
        orderStore.put(orderId, order);
        UniformOrderPayment payment = new UniformOrderPayment(orderId, new BigDecimal("250.00"));
        when(payments.findByOrderId(orderId)).thenReturn(Optional.of(payment));

        service().cancel(orderId, "refund please");

        assertThat(payment.getStatus()).isEqualTo(UniformOrderPaymentStatus.REFUND_PENDING);
        verify(payments).save(payment);
    }

    @Test
    void cancel_freeOrder_neverTouchesPayments() {
        UUID orderId = UUID.randomUUID();
        orderStore.put(orderId, orderInStatus(UniformOrderStatus.ORDERED, orderId)); // totalAmount = ZERO by construction

        service().cancel(orderId, "no longer needed");

        verify(payments, never()).findByOrderId(any());
        verify(payments, never()).save(any());
    }
}
