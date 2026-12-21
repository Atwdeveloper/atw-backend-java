package in.anytimework.atwbackend.payroll.settings.api.admin.dto;

import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingView;
import in.anytimework.atwbackend.payroll.settings.domain.NumberRule;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingGroup;
import in.anytimework.atwbackend.payroll.settings.domain.SettingType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

@Schema(description = "One Payroll Setting: what it is, its value on the asked date and the changes scheduled after.")
public record PayrollSettingResponse(
        PayrollSettingKey key,
        SettingGroup group,
        @Schema(example = "Month & time") String groupLabel,
        @Schema(example = "Normal working-day hours") String label,
        @Schema(description = "The value's shape: NUMBER, CHOICE, MONTH_DAYS, TIME_WINDOW or CANCELLATION_WINDOWS.")
        SettingType type,
        @Schema(description = "NUMBER only: hours, %, ₹, ×, days, minutes ...", nullable = true) String unit,
        @Schema(description = "Month days only: a change must start on the 1st of a month.")
        boolean changesOnlyFromFirstOfMonth,
        @Schema(description = "What the setting is used for, in plain words.") String usedFor,
        @Schema(description = "CHOICE only: the allowed values in screen order.") List<Choice> choices,
        @Schema(description = "NUMBER only: the limits.", nullable = true) Limits limits,
        @Schema(description = "The value in force on the asked date; absent when there is none.", nullable = true)
        PayrollSettingRowResponse current,
        @Schema(description = "Changes scheduled after the asked date, nearest first.")
        List<PayrollSettingRowResponse> upcoming) {

    @Schema(description = "One allowed value of a CHOICE setting.")
    public record Choice(@Schema(example = "WARN") String value, @Schema(example = "Warn") String label) {
    }

    @Schema(description = "A NUMBER setting's limits.")
    public record Limits(BigDecimal min,
                         @Schema(description = "true: the value must be above `min`, not equal to it.") boolean minExclusive,
                         @Schema(nullable = true) BigDecimal max,
                         @Schema(description = "true: no decimals.") boolean wholeNumber) {

        static Limits from(NumberRule rule) {
            return rule == null ? null : new Limits(rule.min(), rule.minExclusive(), rule.max(), rule.wholeNumber());
        }
    }

    public static PayrollSettingResponse from(PayrollSettingView view) {
        PayrollSettingKey key = view.key();
        return new PayrollSettingResponse(key, key.group(), key.group().label(), key.label(), key.type(), key.unit(),
                key.firstOfMonthOnly(), key.usedFor(),
                view.choices().stream().map(c -> new Choice(c.token(), c.label())).toList(),
                Limits.from(view.numberRule()), PayrollSettingRowResponse.from(view.current()),
                view.upcoming().stream().map(PayrollSettingRowResponse::from).toList());
    }
}
