package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link StatutoryVersionReader}, payroll's read of the statutory law for late-notice arrears (step 2a-3), against the
 * real database: one version of any status with its category, the live late notices oldest saved first, a version's
 * previous live version and the date of its next one (cancelled versions never count), and every component a category
 * ever had.
 *
 * <p>{@code @Transactional}: the versions are saved through the real {@link StatutoryService} and rolled back after
 * each test, so they never commit: payroll's after-commit listener never runs an arrears pass for them, and the law the
 * other tests share is never changed. The late notices are dated 10 days ago, the later versions 30 and 60 days
 * ahead.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class StatutoryVersionReaderIntegrationTest {

    @Autowired
    private StatutoryVersionReader reader;
    @Autowired
    private StatutoryService service;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    /** A version of a category: one saved through {@link StatutoryService} (rolled back), or a seed. */
    private record Saved(UUID categoryId, StatutoryVersionView version) {
        UUID id() {
            return version.id();
        }
    }

    /**
     * Any version, live or cancelled, comes with its category's id, code and name; one that doesn't exist is empty.
     */
    @Test
    void version_readsAVersionOfAnyStatusWithItsCategory_andAnUnknownOneIsEmpty() {
        StatutoryCategoryView esic = category("ESIC", today());
        Saved future = save(esic.id(), esic.inForce(), today().plusDays(30), false,
                r -> r.name().equals("Employee ESIC") ? rate(r, "0.80") : r);
        service.cancelFutureVersion(esic.id(), future.id());

        StatutoryVersionReader.LateNotice read = reader.version(future.id()).orElseThrow();

        assertThat(read.categoryId()).isEqualTo(esic.id());
        assertThat(read.categoryCode()).isEqualTo("ESIC");
        assertThat(read.categoryName()).isEqualTo(esic.name());
        assertThat(read.version().id()).isEqualTo(future.id());
        assertThat(read.version().status()).as("a cancelled version is read too")
                .isEqualTo(StatutoryVersionStatus.CANCELLED);
        assertThat(read.version().effectiveFrom()).isEqualTo(today().plusDays(30));
        assertThat(read.version().rows()).extracting(StatutoryRowView::componentId).as("with its rows")
                .containsExactlyInAnyOrderElementsOf(esic.inForce().rows().stream()
                        .map(StatutoryRowView::componentId).toList());
        assertThat(rowNamed(read.version(), "Employee ESIC").ratePercent()).isEqualByComparingTo("0.80");
        assertThat(reader.version(UUID.randomUUID())).isEmpty();
    }

    /**
     * The live late notices, oldest saved first: neither a version saved without the option (the seeds, a future
     * change) nor a cancelled late notice is one. With their neighbours, each notice comes with the live version before
     * it and the date of the next live one.
     */
    @Test
    void liveLateNotices_areTheActiveLateNotices_oldestSavedFirst_withTheirNeighbours() {
        LocalDate x = today().minusDays(10);
        StatutoryCategoryView esic = category("ESIC", x);
        StatutoryCategoryView epf = category("EPF", x);
        Saved esicNotice = save(esic.id(), esic.inForce(), x, true,
                r -> r.name().equals("Employee ESIC") ? rate(r, "1") : r);
        Saved epfNotice = save(epf.id(), epf.inForce(), x, true, r -> r.name().equals("EDLI") ? rate(r, "0.75") : r);
        Saved esicFuture = save(esic.id(), esicNotice.version(), today().plusDays(30), false, r -> r);
        UUID cancelledNotice = cancelledLateNotice(esic.id(), esic.inForce().id(), x.plusDays(3));

        List<UUID> live = reader.liveLateNotices().stream().map(n -> n.version().id()).toList();

        assertThat(live).as("oldest saved first").containsSubsequence(esicNotice.id(), epfNotice.id());
        assertThat(live).doesNotContain(esic.inForce().id(), epf.inForce().id(), esicFuture.id(), cancelledNotice);
        StatutoryVersionReader.LateNotice notice = reader.liveLateNotices().stream()
                .filter(n -> n.version().id().equals(esicNotice.id()))
                .findFirst()
                .orElseThrow();
        assertThat(notice.categoryId()).isEqualTo(esic.id());
        assertThat(notice.categoryCode()).isEqualTo("ESIC");
        assertThat(notice.version().lateNotice()).isTrue();

        StatutoryVersionReader.LateNoticeWithNeighbours withNeighbours = reader.liveLateNoticesWithNeighbours().stream()
                .filter(n -> n.notice().version().id().equals(esicNotice.id()))
                .findFirst()
                .orElseThrow();
        assertThat(withNeighbours.previous()).as("the live version it replaced").isNotNull()
                .extracting(StatutoryVersionView::id).isEqualTo(esic.inForce().id());
        assertThat(withNeighbours.nextLiveDate()).as("the cancelled notice in between doesn't count")
                .isEqualTo(today().plusDays(30));
        assertThat(reader.liveLateNoticesWithNeighbours()).extracting(n -> n.notice().version().id())
                .containsSubsequence(esicNotice.id(), epfNotice.id())
                .doesNotContain(esicFuture.id(), cancelledNotice);
    }

    /**
     * A version's previous live version is the live one with the latest date before it, and its next live date the
     * first live date after it: a cancelled version in between counts for neither. The first version has no previous
     * one; an unknown id has neither.
     */
    @Test
    void previousLive_andNextLiveDate_skipCancelledVersions() {
        LocalDate x = today().minusDays(10);
        StatutoryCategoryView esic = category("ESIC", x);
        StatutoryVersionView seed = esic.inForce();
        Saved notice = save(esic.id(), seed, x, true, r -> r.name().equals("Employee ESIC") ? rate(r, "1") : r);
        Saved cancelled = save(esic.id(), notice.version(), today().plusDays(30), false,
                r -> r.name().equals("Employee ESIC") ? rate(r, "1.10") : r);
        Saved later = save(esic.id(), notice.version(), today().plusDays(60), false,
                r -> r.name().equals("Employee ESIC") ? rate(r, "1.20") : r);
        service.cancelFutureVersion(esic.id(), cancelled.id());

        assertThat(reader.previousLive(notice.id())).as("the version the notice replaced")
                .hasValueSatisfying(v -> assertThat(v.id()).isEqualTo(seed.id()));
        assertThat(reader.nextLiveDate(notice.id())).as("not the cancelled change of %s", today().plusDays(30))
                .contains(today().plusDays(60));
        assertThat(reader.previousLive(later.id())).as("not the cancelled change before it")
                .hasValueSatisfying(v -> assertThat(v.id()).isEqualTo(notice.id()));
        assertThat(reader.previousLive(cancelled.id())).as("a cancelled version's own neighbours are still read")
                .hasValueSatisfying(v -> assertThat(v.id()).isEqualTo(notice.id()));

        UUID first = jdbc.queryForObject("SELECT id FROM statutory_category_version WHERE statutory_category_id = ? "
                + "AND status = 'ACTIVE' ORDER BY effective_from, created_at LIMIT 1", UUID.class, esic.id());
        assertThat(reader.previousLive(first)).as("the category's first version").isEmpty();
        assertThat(reader.previousLive(UUID.randomUUID())).isEmpty();
        assertThat(reader.nextLiveDate(UUID.randomUUID())).isEmpty();
    }

    /**
     * Every component the category ever had, also one that only starts in a version still ahead (the candidate days
     * of a notice look for lines of any of them), and none of another category.
     */
    @Test
    void componentIds_areEveryComponentTheCategoryEverHad() {
        StatutoryCategoryView esic = category("ESIC", today());
        StatutoryCategoryView epf = category("EPF", today());
        List<StatutorySnapshot.Row> rows = new ArrayList<>(rows(esic.inForce()));
        rows.add(new StatutorySnapshot.Row(null, "ESIC Reader Test Row", PaidBy.COMPANY, "Not in any file", true,
                new BigDecimal("0.10"), null, null, null, StatutoryRounding.UP));
        StatutoryChangeResult added = service.changeFromDate(esic.id(), new StatutoryProposal(today().plusDays(30),
                false, "Integration test: a new row", snapshot(esic.inForce(), rows)));
        UUID newComponent = added.version().rows().stream()
                .filter(r -> r.name().equals("ESIC Reader Test Row"))
                .findFirst()
                .orElseThrow()
                .componentId();

        assertThat(reader.componentIds(esic.id()))
                .containsAll(esic.inForce().rows().stream().map(StatutoryRowView::componentId).toList())
                .contains(newComponent)
                .doesNotContainAnyElementsOf(epf.inForce().rows().stream().map(StatutoryRowView::componentId).toList());
    }

    // ================================================================================================ helpers

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private StatutoryCategoryView category(String code, LocalDate asOf) {
        return service.listCategories(asOf).stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    /**
     * Saves a version of the category from {@code date} (a late notice if {@code lateNotice}) through the real save:
     * {@code basis}'s rules and rows, each row passed through {@code edit}.
     */
    private Saved save(UUID categoryId, StatutoryVersionView basis, LocalDate date, boolean lateNotice,
                       UnaryOperator<StatutorySnapshot.Row> edit) {
        List<StatutorySnapshot.Row> rows = rows(basis).stream().map(edit).toList();
        StatutoryChangeResult result = service.changeFromDate(categoryId, new StatutoryProposal(date, lateNotice,
                "Integration test change", snapshot(basis, rows)));
        return new Saved(categoryId, result.version());
    }

    /**
     * A cancelled late notice of the category (written with plain SQL in this test's transaction: the real cancel only
     * takes a version whose date is still ahead, which a late notice never is), a copy of {@code copyOf}'s rules.
     */
    private UUID cancelledLateNotice(UUID categoryId, UUID copyOf, LocalDate date) {
        UUID id = UUID.randomUUID();
        assertThat(jdbc.update("INSERT INTO statutory_category_version (id, statutory_category_id, effective_from, "
                + "category_active, eligibility_rule, wage_limit, eligibility_period, apply_fifty_percent_rule, "
                + "late_notice, reason, status) SELECT ?, ?, ?, category_active, eligibility_rule, wage_limit, "
                + "eligibility_period, apply_fifty_percent_rule, TRUE, 'Integration test: a cancelled late notice', "
                + "'CANCELLED' FROM statutory_category_version WHERE id = ?", id, categoryId, date, copyOf)).isOne();
        return id;
    }

    private static List<StatutorySnapshot.Row> rows(StatutoryVersionView version) {
        return version.rows().stream().map(r -> new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(),
                r.reportField(), r.active(), r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(),
                r.rounding())).toList();
    }

    private static StatutorySnapshot snapshot(StatutoryVersionView basis, List<StatutorySnapshot.Row> rows) {
        return new StatutorySnapshot(basis.categoryActive(), basis.eligibilityRule(), basis.wageLimit(),
                basis.eligibilityPeriod(), basis.applyFiftyPercentRule(), rows);
    }

    private static StatutorySnapshot.Row rate(StatutorySnapshot.Row r, String rate) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                new BigDecimal(rate), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutoryRowView rowNamed(StatutoryVersionView version, String name) {
        return version.rows().stream().filter(r -> r.name().equals(name)).findFirst().orElseThrow();
    }
}
