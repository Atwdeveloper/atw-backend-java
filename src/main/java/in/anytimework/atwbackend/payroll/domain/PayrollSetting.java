package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;

/**
 * A date-effective payroll policy switch (see {@link PayrollSettingKey}), effective from a given date.
 * Same versioned/effective-dated/append-only shape as {@link PayrollRate} - {@code settingKey}/
 * {@code settingValue}/{@code effectiveFrom} have no setters; a correction is always a new row, never an
 * edit. The only mutation allowed is {@link #activate()}/{@link #deactivate()}.
 *
 * <p>{@code settingValue} is a plain {@code varchar(20)}, not its own per-key Java enum - each key's set
 * of allowed string values is enforced by the {@code chk_payroll_setting_value} CHECK constraint at the
 * database (see {@code V49__payroll.sql}'s migration comment), keyed by {@code setting_key} so each key can
 * carry its own independent allowed-value domain. This is deliberate: it lets a future key with entirely
 * different allowed values be added by a later migration's {@code ALTER TABLE ... DROP/ADD CONSTRAINT}
 * alone, without this entity or {@code PayrollSettingService}'s validation logic ever changing.</p>
 */
@Getter
@Entity
@Table(name = "payroll_setting")
public class PayrollSetting extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "setting_key", nullable = false, length = 40)
    private PayrollSettingKey settingKey;

    @Column(name = "setting_value", nullable = false, length = 20)
    private String settingValue;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected PayrollSetting() {
        // required by JPA
    }

    public PayrollSetting(PayrollSettingKey settingKey, String settingValue, LocalDate effectiveFrom) {
        this.settingKey = settingKey;
        this.settingValue = settingValue;
        this.effectiveFrom = effectiveFrom;
        this.status = ActiveStatus.ACTIVE;
    }

    public void activate() {
        this.status = ActiveStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = ActiveStatus.INACTIVE;
    }
}
