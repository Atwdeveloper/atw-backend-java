package in.anytimework.atwbackend.payroll.paystructure.domain;

import java.util.UUID;

/**
 * One name a component identity had in one ACTIVE version of its structure, as stored (design §4.3, §6.2). The rule
 * checker uses the full list to refuse a name that a DIFFERENT identity used in an activated version, so old payslips
 * and reports never show two different components under one name. Read with
 * {@code PayStructureComponentRepository.findActiveNameHistory}, a single query (no entity loading).
 */
public record ComponentNameHistory(UUID componentId, int versionNo, String name) {
}
