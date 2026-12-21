package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentBaseItem;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentBaseItemRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentStatutory;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentStatutoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategory;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Every write to a draft's rows (design §5): the whole content at once (Start a draft, Copy), one component at a
 * time (add, edit, order, status, delete: step-1b part 2), the switch row, and Discard. Nothing here decides a rule:
 * the services evaluate with {@link PayStructureRules} first and pass the approved {@link ComponentSpec} in, so what
 * is saved is exactly what was checked.
 *
 * <p><b>The Hibernate trap.</b> At flush time Hibernate runs INSERTs before DELETEs, so "delete the old children,
 * insert the new ones" through {@code deleteAll} could break a unique key ((row, base), (row, category),
 * (version, category), (version, component)). Every replacement here therefore deletes with the repositories' bulk
 * JPQL deletes, which run at once, before inserting. Copy and Discard delete child first: base items → ticks →
 * switch row → component rows → (version) → orphan identities.</p>
 *
 * <p><b>Guard (cross-check C4a):</b> a base item may only name an identity of the SAME structure. The foreign key
 * points at the global {@code pay_component} table, so the database alone would accept another structure's id.</p>
 *
 * <p>{@code Propagation.MANDATORY}: always part of the caller's draft-write transaction, after {@link DraftGuard}.</p>
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class PayStructureVersionWriter {

    private final PayStructureVersionRepository versions;
    private final PayComponentRepository identities;
    private final PayStructureComponentRepository rows;
    private final PayComponentBaseItemRepository baseItems;
    private final PayStructureComponentStatutoryRepository ticks;
    private final PayStructureStatutoryCategoryRepository switches;

    public PayStructureVersionWriter(PayStructureVersionRepository versions, PayComponentRepository identities,
                                     PayStructureComponentRepository rows, PayComponentBaseItemRepository baseItems,
                                     PayStructureComponentStatutoryRepository ticks,
                                     PayStructureStatutoryCategoryRepository switches) {
        this.versions = versions;
        this.identities = identities;
        this.rows = rows;
        this.baseItems = baseItems;
        this.ticks = ticks;
        this.switches = switches;
    }

    // ============================================================================================ whole versions

    /** A new DRAFT version (design D19): {@code versionNo} is the structure's highest number + 1. */
    public PayStructureVersion createDraft(UUID structureId, int versionNo, String note) {
        return versions.save(PayStructureVersion.createDraft(structureId, versionNo, note));
    }

    /** A new identity of {@code kind} in the structure; the database id is what every later write uses. */
    public UUID createIdentity(UUID structureId, ComponentKind kind) {
        return identities.save(PayComponent.create(structureId, kind)).getId();
    }

    /**
     * Replaces the whole content of a draft with {@code spec} (Start a draft, Copy): every component row with its base
     * items and ticks, and the switch row (one explicit row per category in the spec; no row = off). Every component
     * id must already be an identity of the structure.
     */
    public void replaceContent(UUID structureId, UUID versionId, PayStructureSpec spec) {
        Objects.requireNonNull(spec, "spec");
        requireSameStructure(structureId, spec.components());
        deleteChildren(versionId);
        for (ComponentSpec component : spec.components()) {
            insertRow(versionId, component);
        }
        insertSwitches(versionId, spec.categorySwitches());
        rows.flush();
    }

    /**
     * Deletes a draft (Discard, design D20): its base items, ticks, switch row, component rows, the version row, and
     * then every identity of the structure left with no rows (the ones created only in this draft). The next draft
     * reuses the number.
     */
    public void deleteDraft(UUID structureId, PayStructureVersion draft) {
        if (!draft.isDraft()) {
            throw new IllegalStateException("Only a draft can be deleted, not version " + draft.getVersionNo());
        }
        deleteChildren(draft.getId());
        versions.delete(draft);
        versions.flush();
        identities.deleteOrphans(structureId);
    }

    /**
     * Deletes the structure's identities that no row and no base item uses any more (design §5); returns how many.
     * Copy calls it after replacing a draft, so identities created only in the replaced content disappear.
     */
    public int deleteOrphans(UUID structureId) {
        return identities.deleteOrphans(structureId);
    }

    // ============================================================================================ one component

    /**
     * Adds a NEW component to a draft (step-1b part 2, #7). The rule checker evaluated it with a temporary id; here
     * the identity is created first and its database id replaces the temporary one (a client id is never trusted).
     *
     * @return the new identity id (the API's {@code componentId})
     */
    public UUID addComponent(UUID structureId, UUID versionId, ComponentSpec evaluated) {
        Objects.requireNonNull(evaluated, "evaluated");
        UUID id = createIdentity(structureId, evaluated.kind());
        ComponentSpec saved = withComponentId(evaluated, id);
        requireSameStructure(structureId, List.of(saved));
        insertRow(versionId, saved);
        rows.flush();
        return id;
    }

    /**
     * Saves an edited component (step-1b part 2, #8): its settings in place, and its base items and ticks replaced
     * (bulk delete for this row, then insert) when they changed.
     */
    public void updateComponent(UUID structureId, PayStructureComponent row, ComponentSpec spec) {
        Objects.requireNonNull(row, "row");
        Objects.requireNonNull(spec, "spec");
        requireSameStructure(structureId, List.of(spec));
        ComponentSpec current = row.toSpec(currentBaseIds(row.getId()), currentTickIds(row.getId()));
        row.applySettings(spec);
        if (!current.baseComponentIds().equals(spec.baseComponentIds())) {
            baseItems.deleteByComponentRowId(row.getId());
            insertBaseItems(row.getId(), spec.baseComponentIds());
        }
        if (!current.statutoryCategoryIds().equals(spec.statutoryCategoryIds())) {
            ticks.deleteByComponentRowId(row.getId());
            insertTicks(row.getId(), spec.statutoryCategoryIds());
        }
        rows.flush();
    }

    /** Status toggle (step-1b part 2, #17). */
    public void changeStatus(PayStructureComponent row, boolean active) {
        row.changeActive(active);
        rows.flush();
    }

    /**
     * New display orders (step-1b part 2, #11): every row whose order differs from {@code after} moves; the others are
     * not touched. {@code rowsByComponent} are the draft's managed rows by identity id.
     */
    public void applyOrder(Map<UUID, PayStructureComponent> rowsByComponent, PayStructureSpec after) {
        for (ComponentSpec c : after.components()) {
            PayStructureComponent row = rowsByComponent.get(c.componentId());
            if (row == null) {
                throw new IllegalArgumentException("Component " + c.componentId() + " is not in the draft");
            }
            if (row.getDisplayOrder() != c.displayOrder()) {
                row.moveTo(c.displayOrder());
            }
        }
        rows.flush();
    }

    /**
     * Switch-row save (design D9, step-1b part 2, #12): one explicit row per category given, created or changed;
     * categories not given keep their row (or stay off without one).
     */
    public void upsertSwitches(UUID versionId, Map<UUID, Boolean> changes) {
        Map<UUID, PayStructureStatutoryCategory> existing = switches.findByPayStructureVersionId(versionId).stream()
                .collect(Collectors.toMap(PayStructureStatutoryCategory::getStatutoryCategoryId, s -> s));
        List<PayStructureStatutoryCategory> created = new ArrayList<>();
        changes.forEach((categoryId, enabled) -> {
            PayStructureStatutoryCategory row = existing.get(categoryId);
            if (row == null) {
                created.add(new PayStructureStatutoryCategory(versionId, categoryId, Boolean.TRUE.equals(enabled)));
            } else if (row.isEnabled() != Boolean.TRUE.equals(enabled)) {
                row.changeEnabled(Boolean.TRUE.equals(enabled));
            }
        });
        switches.saveAll(created);
        switches.flush();
    }

    /**
     * Deletes one component from a draft (design D8, step-1b part 2, #10): its base items and ticks, the row, then its
     * identity through {@link PayComponentRepository#deleteOrphans}, which keeps an identity that something still
     * uses instead of failing on a foreign key.
     */
    public void deleteComponent(UUID structureId, PayStructureComponent row) {
        baseItems.deleteByComponentRowId(row.getId());
        ticks.deleteByComponentRowId(row.getId());
        rows.delete(row);
        rows.flush();
        identities.deleteOrphans(structureId);
    }

    // ============================================================================================ internals

    private void deleteChildren(UUID versionId) {
        baseItems.deleteByVersionId(versionId);
        ticks.deleteByVersionId(versionId);
        switches.deleteByVersionId(versionId);
        rows.deleteByVersionId(versionId);
    }

    private void insertRow(UUID versionId, ComponentSpec component) {
        PayStructureComponent row = rows.save(PayStructureComponent.create(versionId, component));
        insertBaseItems(row.getId(), component.baseComponentIds());
        insertTicks(row.getId(), component.statutoryCategoryIds());
    }

    private void insertBaseItems(UUID rowId, Collection<UUID> baseIds) {
        if (!baseIds.isEmpty()) {
            baseItems.saveAll(baseIds.stream().map(b -> new PayComponentBaseItem(rowId, b)).toList());
        }
    }

    private void insertTicks(UUID rowId, Collection<UUID> categoryIds) {
        if (!categoryIds.isEmpty()) {
            ticks.saveAll(categoryIds.stream().map(c -> new PayStructureComponentStatutory(rowId, c)).toList());
        }
    }

    private void insertSwitches(UUID versionId, Map<UUID, Boolean> categorySwitches) {
        if (!categorySwitches.isEmpty()) {
            switches.saveAll(categorySwitches.entrySet().stream()
                    .map(e -> new PayStructureStatutoryCategory(versionId, e.getKey(), Boolean.TRUE.equals(e.getValue())))
                    .toList());
        }
    }

    private Set<UUID> currentBaseIds(UUID rowId) {
        return baseItems.findByPayStructureComponentIdIn(List.of(rowId)).stream()
                .map(PayComponentBaseItem::getBasePayComponentId).collect(Collectors.toSet());
    }

    private Set<UUID> currentTickIds(UUID rowId) {
        return ticks.findByPayStructureComponentIdIn(List.of(rowId)).stream()
                .map(PayStructureComponentStatutory::getStatutoryCategoryId).collect(Collectors.toSet());
    }

    /**
     * Cross-check C4a: every component and every base item must be an identity of {@code structureId}. Copy drops
     * other structures' ids before writing, so this only fails on a programming error.
     */
    private void requireSameStructure(UUID structureId, Collection<ComponentSpec> components) {
        Set<UUID> own = identities.findByPayStructureId(structureId).stream().map(PayComponent::getId)
                .collect(Collectors.toSet());
        for (ComponentSpec c : components) {
            if (!own.contains(c.componentId())) {
                throw new IllegalStateException("Component " + c.componentId() + " is not an identity of structure "
                        + structureId);
            }
            for (UUID base : c.baseComponentIds()) {
                if (!own.contains(base)) {
                    throw new IllegalStateException("Base item " + base + " of " + c.name()
                            + " is not an identity of structure " + structureId);
                }
            }
        }
    }

    /** {@code spec} with another identity id (ComponentSpec has no wither for it on purpose: ids rarely change). */
    static ComponentSpec withComponentId(ComponentSpec spec, UUID id) {
        return new ComponentSpec(id, spec.kind(), spec.name(), spec.payslipName(), spec.active(), spec.displayOrder(),
                spec.method(), spec.value(), spec.insidePayRate(), spec.companyMin(), spec.companyMax(),
                spec.countsAsWages(), spec.statutoryCategoryIds(), spec.baseComponentIds(), spec.applyBonusCeiling(),
                spec.paidWhen(), spec.startsAfter());
    }
}
