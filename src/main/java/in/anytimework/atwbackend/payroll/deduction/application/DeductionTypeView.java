package in.anytimework.atwbackend.payroll.deduction.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.time.Instant;
import java.util.UUID;

public record DeductionTypeView(UUID id, String name, String payslipName, boolean needsApproval, int displayOrder,
                                ActiveStatus status, Instant createdAt, Instant updatedAt) {
}
