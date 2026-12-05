package in.anytimework.atwbackend.uniform.application;

import java.util.List;
import java.util.UUID;

/** Input to {@link UniformOrderService#placeOrder} - no admin id field: the service resolves the acting admin from its own injected {@code CurrentAdmin}, same convention {@code VacancyService} uses. */
public record PlaceUniformOrderCommand(UUID workerId, List<OrderLine> lines) {

    public record OrderLine(UUID uniformItemId, String size, Integer quantity) {
    }
}
