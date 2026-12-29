package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.DeductionPreviewView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record DeductionPreviewResponse(
        UUID vacancyApplicationId,
        String vacancyCode,
        @Schema(description = "The start the deduction would get (the default filled in when none was sent).")
        LocalDate deductFrom,
        LocalDate deductUntil,
        @Schema(description = "The type needs a different admin's approval before anything is taken.")
        boolean needsApproval,
        @Schema(description = "The pay for `deductFrom` is already credited, so that day can't be charged: a one-time "
                + "deduction comes out of the next worked day, a recurring one starts with it.")
        boolean fromDayAlreadyCredited,
        @Schema(description = "What will happen, in plain sentences, in order: show them as sent.")
        List<String> notes
) {
    public static DeductionPreviewResponse from(DeductionPreviewView v) {
        return new DeductionPreviewResponse(v.vacancyApplicationId(), v.vacancyCode(), v.deductFrom(), v.deductUntil(),
                v.needsApproval(), v.fromDayAlreadyCredited(), v.notes());
    }
}
