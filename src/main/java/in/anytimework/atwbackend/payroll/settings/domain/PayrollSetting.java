package in.anytimework.atwbackend.payroll.settings.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One dated value of a Payroll Setting (plan §4.4, §9.4): "{@code key} is {@code value} from {@code effectiveFrom}",
 * with the reason for the change. Exactly one value column is filled (Month days: mode in {@code valueText} plus N in
 * {@code valueNumber} for Fixed); {@code PayrollSettingValues} turns the columns into a typed value and back.
 *
 * <p>Never edited: a change is always a new row. Only a row whose date is still ahead can be cancelled
 * ({@link #cancel()}), which keeps it for the history and frees its date.</p>
 */
@Getter
@Entity
@Table(name = "payroll_setting")
public class PayrollSetting extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "setting_key", nullable = false, updatable = false, length = 40)
    private PayrollSettingKey settingKey;

    @Column(name = "value_number", updatable = false, precision = 14, scale = 4)
    private BigDecimal valueNumber;

    @Column(name = "value_text", updatable = false, length = 40)
    private String valueText;

    /** JSON text (Jackson writes and reads it in {@code PayrollSettingValues}); Postgres stores it as JSONB. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "value_json", updatable = false, columnDefinition = "jsonb")
    private String valueJson;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PayrollSettingStatus status;

    protected PayrollSetting() {
        // required by JPA
    }

    public PayrollSetting(PayrollSettingKey settingKey, BigDecimal valueNumber, String valueText, String valueJson,
                          LocalDate effectiveFrom, String reason) {
        this.settingKey = settingKey;
        this.valueNumber = valueNumber;
        this.valueText = valueText;
        this.valueJson = valueJson;
        this.effectiveFrom = effectiveFrom;
        this.reason = reason;
        this.status = PayrollSettingStatus.ACTIVE;
    }

    public boolean isLive() {
        return status == PayrollSettingStatus.ACTIVE;
    }

    /** Cancels a change whose date is still ahead (the service checks the date). */
    public void cancel() {
        this.status = PayrollSettingStatus.CANCELLED;
    }
}
