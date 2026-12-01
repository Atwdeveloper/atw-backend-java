package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.UUID;

/** Full detail for a pay component row - used for every {@link PayComponentService} component read/mutation. */
public record PayComponentView(UUID id, String code, String name, int displayOrder, ActiveStatus status) {
}
