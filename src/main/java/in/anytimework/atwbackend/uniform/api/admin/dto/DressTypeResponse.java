package in.anytimework.atwbackend.uniform.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.UUID;

public record DressTypeResponse(UUID id, String name, ActiveStatus status) {
}
