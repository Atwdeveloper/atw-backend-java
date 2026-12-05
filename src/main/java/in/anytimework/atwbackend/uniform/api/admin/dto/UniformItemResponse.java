package in.anytimework.atwbackend.uniform.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.math.BigDecimal;
import java.util.UUID;

public record UniformItemResponse(UUID id, String name, UUID dressTypeId, String dressTypeName, BigDecimal price, ActiveStatus status) {
}
