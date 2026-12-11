package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;

import java.util.Set;
import java.util.UUID;

public record UniformOrderSearchCriteria(UUID workerId, Set<UniformOrderStatus> statuses) {
}
