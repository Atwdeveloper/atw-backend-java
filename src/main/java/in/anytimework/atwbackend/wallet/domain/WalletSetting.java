package in.anytimework.atwbackend.wallet.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * One dated value of a wallet setting (wallet v1, build spec D16; table {@code wallet_setting}, V99): "{@code key} is
 * {@code value} from {@code effectiveFrom}", with the reason for the change. The same model as a Payroll Setting, with
 * one number column: rupees with 2 decimals, or a whole count.
 *
 * <p>Never edited: a change is always a new row. Only a row whose date is still ahead can be cancelled
 * ({@link #cancel()}), which keeps it for the history and frees its date. Who made the change is
 * {@code created_by}; who cancelled it is {@code updated_by} (filled by JPA auditing).</p>
 */
@Getter
@Entity
@Table(name = "wallet_setting")
public class WalletSetting extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "setting_key", nullable = false, updatable = false, length = 40)
    private WalletSettingKey settingKey;

    @Column(name = "setting_value", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal settingValue;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private WalletSettingStatus status;

    protected WalletSetting() {
        // required by JPA
    }

    public WalletSetting(WalletSettingKey settingKey, BigDecimal settingValue, LocalDate effectiveFrom, String reason) {
        this.settingKey = Objects.requireNonNull(settingKey, "settingKey");
        this.settingValue = Objects.requireNonNull(settingValue, "settingValue");
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.reason = Objects.requireNonNull(reason, "reason");
        this.status = WalletSettingStatus.ACTIVE;
    }

    public boolean isLive() {
        return status == WalletSettingStatus.ACTIVE;
    }

    /** Cancels a change whose date is still ahead (the service checks the date). */
    public void cancel() {
        this.status = WalletSettingStatus.CANCELLED;
    }
}
