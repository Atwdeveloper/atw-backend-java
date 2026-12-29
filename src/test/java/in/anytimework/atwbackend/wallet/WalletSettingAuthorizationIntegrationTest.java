package in.anytimework.atwbackend.wallet;

import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.wallet.api.admin.AdminWalletSettingController;
import in.anytimework.atwbackend.wallet.api.admin.dto.ScheduleWalletSettingChangeRequest;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Wallet settings reads need {@code wallet.view}; every change (schedule, cancel) is Super Admin only, even for staff
 * holding every wallet permission (wallet v1, build spec D16, C7). The same approach as
 * {@code PayrollSettingAuthorizationIntegrationTest}: the real, Spring-proxied controller under a simulated
 * {@code SecurityContext}. The "allowed" direction for writes sends a date in the past or an unknown id, so passing
 * authorization is proven by a BUSINESS rejection and no setting is ever saved. The admins are real rows made by
 * {@link WalletTestFixture#staff} and {@link WalletTestFixture#superAdmin}, and signed in with
 * {@link WalletTestFixture#actingAs}; the class deletes them and their roles at the end, as
 * {@code AdminWalletAuthorizationIntegrationTest} does.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WalletSettingAuthorizationIntegrationTest {

    @Autowired
    private ApplicationContext context;
    @Autowired
    private AdminWalletSettingController controller;
    @Autowired
    private Clock clock;

    private WalletTestFixture fx;

    @BeforeAll
    void createFixture() {
        fx = new WalletTestFixture(context);
    }

    @AfterAll
    void deleteAdmins() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    /** A change dated two days ago: refused by the business rules ("Pick a future date."), so nothing is saved. */
    private ScheduleWalletSettingChangeRequest pastChange() {
        return new ScheduleWalletSettingChangeRequest(WalletSettingKey.MIN_WITHDRAWAL_AMOUNT, new BigDecimal("5.00"),
                LocalDate.now(clock).minusDays(2), "Authorization test");
    }

    // ================================================================================================ reads

    @Test
    void reads_withoutWalletView_areRejected() {
        UUID noWalletView = fx.staff("wallet.withdraw", "wallet.payout");

        fx.actingAs(noWalletView, () -> {
            assertThatThrownBy(() -> controller.list(null)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.history(WalletSettingKey.MIN_WITHDRAWAL_AMOUNT))
                    .isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void reads_withWalletView_areAllowed() {
        UUID viewer = fx.staff("wallet.view");

        assertThatCode(() -> fx.actingAs(viewer, () -> {
            controller.list(null);
            controller.history(WalletSettingKey.MIN_WITHDRAWAL_AMOUNT);
        })).doesNotThrowAnyException();
    }

    // ================================================================================================ writes

    @Test
    void writes_areSuperAdminOnly_evenWithEveryWalletPermission() {
        UUID walletStaff = fx.staff("wallet.view", "wallet.withdraw", "wallet.payout");

        fx.actingAs(walletStaff, () -> {
            assertThatThrownBy(() -> controller.schedule(pastChange())).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.cancel(UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void writes_passAuthorization_forASuperAdmin() {
        UUID superAdmin = fx.superAdmin();

        fx.actingAs(superAdmin, () -> {
            assertThatThrownBy(() -> controller.schedule(pastChange())).isInstanceOf(BusinessRuleException.class)
                    .hasMessage("Pick a future date.");
            assertThatThrownBy(() -> controller.cancel(UUID.randomUUID()))
                    .isInstanceOf(ResourceNotFoundException.class);
            controller.list(null);
        });
    }
}
