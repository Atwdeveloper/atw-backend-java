package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.Set;
import java.util.UUID;

public record UniformItemSearchCriteria(Set<UUID> dressTypeIds, Set<ActiveStatus> statuses, String search) {
}
