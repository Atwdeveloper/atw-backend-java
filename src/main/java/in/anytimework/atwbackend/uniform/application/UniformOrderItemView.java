package in.anytimework.atwbackend.uniform.application;

import java.math.BigDecimal;
import java.util.UUID;

public record UniformOrderItemView(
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
