package in.anytimework.atwbackend.uniform.api.admin.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record UniformOrderItemResponse(
        UUID id,
        UUID uniformItemId,
        String itemNameSnapshot,
        String dressTypeNameSnapshot,
        String size,
        int quantity,
        boolean free,
        BigDecimal unitPriceSnapshot,
        BigDecimal lineTotal
) {
}
