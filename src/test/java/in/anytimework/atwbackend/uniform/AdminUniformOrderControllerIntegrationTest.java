package in.anytimework.atwbackend.uniform;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.uniform.api.admin.AdminDressTypeController;
import in.anytimework.atwbackend.uniform.api.admin.AdminUniformItemController;
import in.anytimework.atwbackend.uniform.api.admin.AdminUniformOrderController;
import in.anytimework.atwbackend.uniform.api.admin.dto.CancelUniformOrderRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateDressTypeRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateUniformItemRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.PlaceUniformOrderRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformEligibilityResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderLineRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformOrderWorkerAddressResponse;
import in.anytimework.atwbackend.uniform.domain.UniformOrderPaymentRepository;
import in.anytimework.atwbackend.uniform.domain.UniformOrderPaymentStatus;
import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;
import in.anytimework.atwbackend.worker.api.admin.dto.UpdateWorkerAddressRequest;
import in.anytimework.atwbackend.worker.application.WorkerAddressService;
import in.anytimework.atwbackend.worker.domain.AddressType;
import in.anytimework.atwbackend.worker.domain.Gender;
import in.anytimework.atwbackend.worker.domain.Worker;
import in.anytimework.atwbackend.worker.domain.WorkerRepository;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end coverage for the uniform-order lifecycle against the real local Postgres (migrations
 * V59-V62 included) - mirrors {@code AdminVacancyControllerIntegrationTest}'s style, calling the real,
 * Spring-proxied admin controllers (not raw HTTP) under a super-admin {@code SecurityContext} set up once
 * per test (the super-admin bypass and every {@code uniform_*} permission gate are a separate concern,
 * same split {@code AdminVacancyAuthorizationIntegrationTest} makes for vacancy - not duplicated here).
 *
 * <p>This file exists to prove the actual JPQL/schema wiring {@code UniformOrderServiceTest}'s Mockito
 * unit tests cannot (custom {@code @Query} methods, column mappings, FK constraints, pessimistic locking)
 * against a real database - every business-rule branch is already covered there, so this stays
 * intentionally small: one full status-lifecycle happy path, one quota-split-then-cancel path.</p>
 *
 * <p>A worker fixture here is a minimal {@link Worker} row saved directly via {@link WorkerRepository} and
 * moved straight to {@code ACTIVE} - bypassing the full company/vacancy/Aadhaar-KYC pipeline
 * {@code AdminAttendanceControllerIntegrationTest} uses to get one, since this module's free-quota/order
 * logic needs only a real, FK-satisfying worker row, not a real KYC/assignment history (a fresh worker
 * with zero attendance is valid: the free-unit-per-year quota is independent of the "days worked" unlock
 * notification - see {@code UniformOrderService#placeOrder}).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class AdminUniformOrderControllerIntegrationTest {

    @Autowired
    private AdminDressTypeController dressTypeController;
    @Autowired
    private AdminUniformItemController uniformItemController;
    @Autowired
    private AdminUniformOrderController orderController;
    @Autowired
    private UniformOrderPaymentRepository payments;
    @Autowired
    private WorkerRepository workers;
    @Autowired
    private WorkerAddressService workerAddressService;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.format("%09d", Math.abs(UUID.randomUUID().hashCode()) % 1_000_000_000);
    }

    @BeforeEach
    void actAsSuperAdmin() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("uniform-actor-" + unique(),
                "uniform-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Uniform Test Actor", null, true, false));
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", superAdmin.getId().toString())
                .claim("super_admin", true)
                .claim("authorities", List.of("SUPER_ADMIN"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        Authentication authentication = jwtAuthenticationConverter.convert(jwt);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private UUID createActiveWorker() {
        Worker worker = new Worker("UT-" + unique(), "Test", null, "Worker", null,
                Gender.MALE, null, uniqueMobile(), null, null, null);
        worker.changeStatus(WorkerStatus.ACTIVE, "uniform module integration test fixture");
        return workers.save(worker).getId();
    }

    private UUID createDressType() {
        return dressTypeController.create(new CreateDressTypeRequest("IT Dress Type " + unique())).data().id();
    }

    private UUID createUniformItem(UUID dressTypeId, BigDecimal price) {
        return uniformItemController.create(new CreateUniformItemRequest("IT Item " + unique(), dressTypeId, price)).data().id();
    }

    @Test
    void placeOrder_approveDispatchMarkReceived_fullHappyPathOnFreshWorker() {
        UUID workerId = createActiveWorker();
        UUID itemId = createUniformItem(createDressType(), new BigDecimal("300.00"));

        UniformEligibilityResponse eligibility = orderController.eligibility(workerId).data();
        assertThat(eligibility.daysWorked()).isZero();
        assertThat(eligibility.firstFreeUnlocked()).isFalse();
        assertThat(eligibility.freeUnitsPerYear()).isEqualTo(2);
        assertThat(eligibility.freeUnitsRemainingThisYear()).isEqualTo(2);

        PlaceUniformOrderRequest placeRequest = new PlaceUniformOrderRequest(List.of(new UniformOrderLineRequest(itemId, "L", 1)));
        UniformOrderResponse placed = orderController.placeOrder(workerId, placeRequest).data();
        assertThat(placed.status()).isEqualTo(UniformOrderStatus.ORDERED);
        assertThat(placed.totalAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(placed.items()).hasSize(1);
        assertThat(placed.items().get(0).free()).isTrue();

        UUID orderId = placed.id();
        assertThat(orderController.approve(orderId).data().status()).isEqualTo(UniformOrderStatus.APPROVED);
        assertThat(orderController.dispatch(orderId).data().status()).isEqualTo(UniformOrderStatus.DISPATCHED);
        UniformOrderResponse received = orderController.markReceived(orderId).data();
        assertThat(received.status()).isEqualTo(UniformOrderStatus.RECEIVED);

        List<UniformOrderStatus> toStatuses = received.statusHistory().stream().map(h -> h.toStatus()).toList();
        assertThat(toStatuses).containsExactlyInAnyOrder(
                UniformOrderStatus.ORDERED, UniformOrderStatus.APPROVED, UniformOrderStatus.DISPATCHED, UniformOrderStatus.RECEIVED);
    }

    @Test
    void placeOrder_quotaSplit_thenCancel_refundsPaymentAndReturnsFreeQuota() {
        UUID workerId = createActiveWorker();
        UUID itemId = createUniformItem(createDressType(), new BigDecimal("100.00"));

        PlaceUniformOrderRequest placeRequest = new PlaceUniformOrderRequest(List.of(new UniformOrderLineRequest(itemId, "M", 5)));
        UniformOrderResponse placed = orderController.placeOrder(workerId, placeRequest).data();

        assertThat(placed.totalAmount()).isEqualByComparingTo("300.00"); // 2 free + 3 paid @ 100.00 each
        assertThat(placed.items()).hasSize(2);
        assertThat(payments.findByOrderId(placed.id()).map(p -> p.getStatus()))
                .contains(UniformOrderPaymentStatus.PENDING_WALLET_DEBIT);

        UniformOrderResponse cancelled = orderController.cancel(placed.id(), new CancelUniformOrderRequest("Integration test cancel")).data();
        assertThat(cancelled.status()).isEqualTo(UniformOrderStatus.CANCELLED);
        assertThat(payments.findByOrderId(placed.id()).map(p -> p.getStatus()))
                .contains(UniformOrderPaymentStatus.REFUND_PENDING);

        UniformEligibilityResponse eligibilityAfterCancel = orderController.eligibility(workerId).data();
        assertThat(eligibilityAfterCancel.freeUnitsRemainingThisYear()).isEqualTo(2);
    }

    @Test
    void getOrder_includesWorkerMobileEmailAndAddresses_readLiveFromWorkerProfile() {
        String mobile = uniqueMobile();
        Worker worker = new Worker("UT-" + unique(), "Contact", null, "Worker", null,
                Gender.FEMALE, null, mobile, "contact-" + unique() + "@example.com", null, null);
        worker.changeStatus(WorkerStatus.ACTIVE, "uniform module integration test fixture");
        UUID workerId = workers.save(worker).getId();

        StateSummary state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty()).findFirst().orElseThrow();
        CitySummary city = geography.listCities(state.id()).getFirst();
        workerAddressService.update(workerId, AddressType.CURRENT,
                new UpdateWorkerAddressRequest("Worker Hostel", "Sector 18", state.id(), city.id(), "122001"));

        UUID itemId = createUniformItem(createDressType(), new BigDecimal("300.00"));
        UUID orderId = orderController.placeOrder(workerId,
                new PlaceUniformOrderRequest(List.of(new UniformOrderLineRequest(itemId, "L", 1)))).data().id();

        UniformOrderResponse fetched = orderController.get(orderId).data();
        assertThat(fetched.workerMobileNumber()).isEqualTo(mobile);
        assertThat(fetched.workerEmail()).isEqualTo(worker.getPersonalEmail());
        assertThat(fetched.workerCurrentAddress()).isEqualTo(
                new UniformOrderWorkerAddressResponse("Worker Hostel", "Sector 18", city.name(), state.name(), "122001"));
        assertThat(fetched.workerPermanentAddress()).isNull();

        // Live, not snapshotted: a later profile edit shows up on the existing order.
        workerAddressService.update(workerId, AddressType.CURRENT,
                new UpdateWorkerAddressRequest("New Hostel", null, state.id(), city.id(), "122002"));
        assertThat(orderController.get(orderId).data().workerCurrentAddress().line1()).isEqualTo("New Hostel");
    }
}
