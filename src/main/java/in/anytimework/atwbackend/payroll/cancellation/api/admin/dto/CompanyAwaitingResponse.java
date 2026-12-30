package in.anytimework.atwbackend.payroll.cancellation.api.admin.dto;

import in.anytimework.atwbackend.payroll.cancellation.application.CancellationChargeView;

import java.math.BigDecimal;
import java.util.UUID;

/** One company's Cancellation Compensation still awaiting payment (step 2h). */
public record CompanyAwaitingResponse(UUID companyId, String companyName, long charges, BigDecimal total) {

    public static CompanyAwaitingResponse from(CancellationChargeView.CompanyAwaiting v) {
        return new CompanyAwaitingResponse(v.companyId(), v.companyName(), v.charges(), v.total());
    }
}
