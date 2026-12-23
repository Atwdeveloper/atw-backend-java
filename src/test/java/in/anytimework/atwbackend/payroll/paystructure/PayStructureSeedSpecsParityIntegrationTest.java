package in.anytimework.atwbackend.payroll.paystructure;

import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureLoader;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentBaseItemRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentStatutoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the in-memory fixture {@link PayStructureSeedSpecs} is exactly what V69 stored, so the pure engine and
 * rule-checker tests, which start from the fixture, test the real seeds. Read-only: it loads version 1 of each type
 * through the repositories, swaps the database ids for the fixture's (identities by kind, categories by code) and
 * compares every component field and the switch row. A second test reads the same version through
 * {@link PayStructureLoader}, the one reader every service uses.
 */
@SpringBootTest
@ActiveProfiles("test")
class PayStructureSeedSpecsParityIntegrationTest {

    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private PayStructureVersionRepository versions;
    @Autowired
    private PayStructureComponentRepository rows;
    @Autowired
    private PayComponentBaseItemRepository baseItems;
    @Autowired
    private PayStructureComponentStatutoryRepository ticks;
    @Autowired
    private PayStructureStatutoryCategoryRepository switches;
    @Autowired
    private PayStructureLoader loader;
    @Autowired
    private JdbcTemplate jdbc;

    @ParameterizedTest(name = "{0}: the fixture equals V69''s version 1")
    @EnumSource(PayStructureType.class)
    void fixtureMatchesTheSeededVersion1(PayStructureType type) {
        PayStructureSpec fixture = PayStructureSeedSpecs.of(type);
        PayStructureSpec translated = translate(type, loadVersion1(type));

        assertThat(translated.components()).hasSameSizeAs(fixture.components());
        for (ComponentSpec expected : fixture.components()) {
            ComponentSpec actual = translated.components().stream()
                    .filter(c -> c.componentId().equals(expected.componentId())).findFirst().orElseThrow();
            assertThat(actual).as("%s %s", type, expected.name()).isEqualTo(expected);
        }
        assertThat(translated.categorySwitches()).isEqualTo(fixture.categorySwitches());
        // The kinds and their order line up too (Piece Rate has no Overtime Pay).
        assertThat(translated.components().stream().map(ComponentSpec::kind).collect(Collectors.toSet()))
                .isEqualTo(fixture.components().stream().map(ComponentSpec::kind).collect(Collectors.toSet()));
        assertThat(fixture.byId(PayStructureSeedSpecs.id(type, ComponentKind.ALLOWANCE)).orElseThrow().name())
                .isEqualTo("House Rent Allowance");
    }

    /**
     * Stage C2 T4: {@link PayStructureLoader#loadSpec} (what Start a draft, Copy, the views and Try read) gives the
     * fixture exactly, in the fixture's order (section, then display order), with every base list in calculation
     * order.
     */
    @ParameterizedTest(name = "{0}: PayStructureLoader reads V69''s version 1 as the fixture")
    @EnumSource(PayStructureType.class)
    void loaderReadsTheSeededVersion1AsTheFixture(PayStructureType type) {
        PayStructureSpec fixture = PayStructureSeedSpecs.of(type);

        PayStructureSpec translated = translate(type, loader.loadSpec(version1(type).getId(), type));

        assertThat(translated.components()).as("%s: every field, in the same order", type)
                .containsExactlyElementsOf(fixture.components());
        assertThat(translated.categorySwitches()).isEqualTo(fixture.categorySwitches());
        assertThat(translated).isEqualTo(fixture);
        for (ComponentSpec expected : fixture.components()) {
            ComponentSpec actual = translated.byId(expected.componentId()).orElseThrow();
            assertThat(List.copyOf(actual.baseComponentIds())).as("%s %s: base in calculation order", type,
                    expected.name()).containsExactlyElementsOf(expected.baseComponentIds());
        }
    }

    /** The structure's version 1 (seeded ACTIVE). */
    private PayStructureVersion version1(PayStructureType type) {
        PayStructure structure = structures.findByVacancyTypeAndCompanyIdIsNullAndVacancyIdIsNull(type).orElseThrow();
        return versions.findActiveVersions(structure.getId()).stream()
                .filter(v -> v.getVersionNo() == 1).findFirst().orElseThrow();
    }

    /**
     * The spec with the database ids swapped for the fixture's: identities by kind (the seeds have one row per kind),
     * categories by code.
     */
    private PayStructureSpec translate(PayStructureType type, PayStructureSpec seeded) {
        Map<UUID, UUID> ids = new HashMap<>();
        for (ComponentSpec row : seeded.components()) {
            ids.put(row.componentId(), PayStructureSeedSpecs.id(type, row.kind()));
        }
        Map<String, UUID> fixtureCategoryByCode = Map.of(
                "EPF", PayStructureSeedSpecs.EPF,
                "ESIC", PayStructureSeedSpecs.ESIC,
                "GRATUITY", PayStructureSeedSpecs.GRATUITY);
        Map<UUID, String> codeById = new HashMap<>();
        jdbc.query("SELECT id, code FROM statutory_category",
                rs -> {
                    codeById.put(rs.getObject("id", UUID.class), rs.getString("code"));
                });
        Map<UUID, UUID> categories = new HashMap<>();
        codeById.forEach((id, code) -> categories.put(id, fixtureCategoryByCode.get(code)));

        List<ComponentSpec> translated = seeded.components().stream()
                .map(c -> new ComponentSpec(ids.get(c.componentId()), c.kind(), c.name(), c.payslipName(), c.active(),
                        c.displayOrder(), c.method(), c.value(), c.insidePayRate(), c.companyMin(), c.companyMax(),
                        c.countsAsWages(), mapAll(c.statutoryCategoryIds(), categories),
                        mapAll(c.baseComponentIds(), ids), c.applyBonusCeiling(), c.paidWhen(), c.startsAfter()))
                .toList();
        Map<UUID, Boolean> switchRow = seeded.categorySwitches().entrySet().stream()
                .collect(Collectors.toMap(e -> categories.get(e.getKey()), Map.Entry::getValue));
        return new PayStructureSpec(type, translated, switchRow);
    }

    private PayStructureSpec loadVersion1(PayStructureType type) {
        PayStructureVersion v1 = version1(type);
        List<PayStructureComponent> versionRows = rows.findByPayStructureVersionId(v1.getId());
        List<UUID> rowIds = versionRows.stream().map(PayStructureComponent::getId).toList();

        Map<UUID, Set<UUID>> basesByRow = new HashMap<>();
        baseItems.findByPayStructureComponentIdIn(rowIds).forEach(b -> basesByRow
                .computeIfAbsent(b.getPayStructureComponentId(), k -> new LinkedHashSet<>()).add(b.getBasePayComponentId()));
        Map<UUID, Set<UUID>> ticksByRow = new HashMap<>();
        ticks.findByPayStructureComponentIdIn(rowIds).forEach(t -> ticksByRow
                .computeIfAbsent(t.getPayStructureComponentId(), k -> new LinkedHashSet<>()).add(t.getStatutoryCategoryId()));
        Map<UUID, Boolean> switchRow = new HashMap<>();
        switches.findByPayStructureVersionId(v1.getId())
                .forEach(s -> switchRow.put(s.getStatutoryCategoryId(), s.isEnabled()));

        List<ComponentSpec> components = versionRows.stream()
                .map(r -> r.toSpec(basesByRow.getOrDefault(r.getId(), Set.of()), ticksByRow.getOrDefault(r.getId(), Set.of())))
                .toList();
        return new PayStructureSpec(type, components, switchRow);
    }

    private static Set<UUID> mapAll(Set<UUID> source, Map<UUID, UUID> mapping) {
        Set<UUID> mapped = new LinkedHashSet<>();
        source.forEach(id -> mapped.add(mapping.get(id)));
        return mapped;
    }
}
