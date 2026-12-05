package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.Set;

public record DressTypeSearchCriteria(Set<ActiveStatus> statuses, String search) {
}
