package in.anytimework.atwbackend.uniform.domain;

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
 * An effective-dated, admin-adjustable uniform-program threshold (see {@link UniformSettingType}) -
 * modeled byte-for-byte on the old {@code payroll.domain.PayrollRate}'s proven shape (that class and its
 * {@code payroll_rate} table were dropped by V70, when Payroll Settings replaced them): immutable once created, a correction is always a NEW row with its own
 * {@code effectiveFrom}, never an edit. {@code settingValue} is a plain {@code INTEGER} (not
 * the old {@code PayrollRate}'s generous {@code NUMERIC(14,4)}) - both {@link UniformSettingType} values are
 * whole-number counts (days, units), never a percentage or rupee amount.
 *
 * <p>Deliberately its OWN small table rather than two more {@code PayrollRateType} constants - the
 * research behind this module's implementation plan found Payroll already an informal dumping ground for
 * unrelated cross-cutting constants (grace-period minutes, auto-refill days); adding uniform settings
 * there would perpetuate that smell rather than fix it. Consistent with "one owner per table": the
 * {@code uniform} module owns its own program settings. A genuine shared/platform-wide settings
 * extraction (so Payroll's own constants could migrate out too) is a separate, future cleanup.</p>
 */
@Getter
@Entity
@Table(name = "uniform_setting")
public class UniformSetting extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "setting_type", nullable = false, length = 40)
    private UniformSettingType settingType;

    @Column(name = "setting_value", nullable = false)
    private Integer settingValue;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected UniformSetting() {
        // required by JPA
    }

    public UniformSetting(UniformSettingType settingType, Integer settingValue, LocalDate effectiveFrom) {
        this.settingType = settingType;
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
