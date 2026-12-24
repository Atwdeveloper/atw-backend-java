package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;

import java.time.LocalDate;
import java.util.List;

/**
 * The impact preview of a change (plan §7 "an impact preview before saving", mockup {@code msetpreview}).
 *
 * @param valueBefore   the value in force on {@code effectiveFrom} before the change, in its API shape ({@code null}
 *                      when there is none)
 * @param displayBefore how the screen prints it ({@code —} when none)
 * @param text          the plain-words preview, with a worked example for Month days and the two Cancellation
 *                      settings
 * @param warnings      what saving would warn about (never blocks): published vacancies whose overtime could no longer
 *                      be recorded (payroll redesign step 1h-4); usually empty
 */
public record PayrollSettingPreviewView(PayrollSettingKey key, LocalDate effectiveFrom, Object valueBefore,
                                        String displayBefore, Object valueAfter, String displayAfter, String text,
                                        List<String> warnings) {

    public PayrollSettingPreviewView {
        warnings = List.copyOf(warnings);
    }
}
