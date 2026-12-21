package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads the names of the Pay Structure components that saved credits point at (plan §9.5): a credit's earning line
 * keeps only the component id, and the name, payslip name and kind live on the credit's Pay Structure version
 * ({@code pay_structure_component}), which never changes once active. Used by the credit detail and the payroll
 * reports.
 *
 * <p>Batched: one query whatever the number of versions. Reads only; it runs in the caller's transaction.</p>
 */
@Component
public class PayComponentNameReader {

    /**
     * Every version asked for, with its components (a LEFT JOIN, so a version is still found when it has none).
     * Reads plain columns, so nothing is loaded into the persistence context.
     */
    private static final String QUERY = "select v.id, v.versionNo, r.payComponentId, r.name, r.payslipName, r.kind,"
            + " r.section, r.displayOrder"
            + " from PayStructureVersion v left join PayStructureComponent r on r.payStructureVersionId = v.id"
            + " where v.id in :ids";

    private final EntityManager entityManager;

    public PayComponentNameReader(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** The component names of these Pay Structure versions; an empty input runs no query. */
    public Names read(Collection<UUID> payStructureVersionIds) {
        if (payStructureVersionIds == null || payStructureVersionIds.isEmpty()) {
            return Names.NONE;
        }
        List<Object[]> rows = entityManager.createQuery(QUERY, Object[].class)
                .setParameter("ids", payStructureVersionIds.stream().distinct().toList())
                .getResultList();
        Map<UUID, Integer> versionNos = new HashMap<>();
        List<ComponentName> names = new ArrayList<>();
        for (Object[] row : rows) {
            UUID versionId = (UUID) row[0];
            int versionNo = ((Number) row[1]).intValue();
            versionNos.put(versionId, versionNo);
            if (row[2] != null) {
                names.add(new ComponentName(versionId, versionNo, (UUID) row[2], (String) row[3], (String) row[4],
                        (ComponentKind) row[5], (PaySection) row[6], ((Number) row[7]).intValue()));
            }
        }
        return new Names(versionNos, names);
    }

    /**
     * One component as one Pay Structure version has it.
     *
     * @param versionNo    the version's number inside its Pay Structure (1, 2, ...)
     * @param displayOrder its place inside its section on that version (for showing lines in screen order)
     */
    public record ComponentName(UUID payStructureVersionId, int versionNo, UUID payComponentId, String name,
                                String payslipName, ComponentKind kind, PaySection section, int displayOrder) {

        /** What a payslip shows: the payslip name, or the name when the payslip name is blank. */
        public String payslipLabel() {
            return payslipName == null || payslipName.isBlank() ? name : payslipName;
        }
    }

    /**
     * The names read for a set of versions. A component id belongs to one Pay Structure, so all the versions that have
     * it are versions of that one structure and their numbers can be compared: {@link #newest} is the highest.
     */
    public static final class Names {

        /** Nothing read (no versions asked for). */
        public static final Names NONE = new Names(Map.of(), List.of());

        private final Map<UUID, Integer> versionNoById;
        private final Map<UUID, Map<UUID, ComponentName>> byVersion = new HashMap<>();
        private final Map<UUID, ComponentName> newestByComponent = new HashMap<>();

        /**
         * @param versionNoById each version's number, keyed by version id
         * @param names         every component row of those versions
         */
        public Names(Map<UUID, Integer> versionNoById, Collection<ComponentName> names) {
            this.versionNoById = Map.copyOf(versionNoById);
            for (ComponentName n : names) {
                byVersion.computeIfAbsent(n.payStructureVersionId(), k -> new HashMap<>()).put(n.payComponentId(), n);
                newestByComponent.merge(n.payComponentId(), n, (a, b) -> b.versionNo() > a.versionNo() ? b : a);
            }
        }

        /** The version's number, if the version was read; empty for an empty id. */
        public Optional<Integer> versionNo(UUID payStructureVersionId) {
            return payStructureVersionId == null ? Optional.empty()
                    : Optional.ofNullable(versionNoById.get(payStructureVersionId));
        }

        /** The component as this version has it; empty for an empty id (a line without a component). */
        public Optional<ComponentName> of(UUID payStructureVersionId, UUID payComponentId) {
            if (payStructureVersionId == null || payComponentId == null) {
                return Optional.empty();
            }
            Map<UUID, ComponentName> components = byVersion.get(payStructureVersionId);
            return components == null ? Optional.empty() : Optional.ofNullable(components.get(payComponentId));
        }

        /** The component as the newest of the versions read has it (the label a month report shows). */
        public Optional<ComponentName> newest(UUID payComponentId) {
            return payComponentId == null ? Optional.empty() : Optional.ofNullable(newestByComponent.get(payComponentId));
        }
    }
}
