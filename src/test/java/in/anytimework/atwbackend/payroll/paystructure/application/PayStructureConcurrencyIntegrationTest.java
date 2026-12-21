package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivateRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureDraftResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.component;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Two Super Admins acting on the Daily structure at the same moment (design D16): {@link DraftGuard} locks the
 * structure row, then compares and bumps the revision, so the second one waits for the first to commit and then
 * finds its revision stale (409). Never two drafts, never two activations, never a 500 from the database.
 *
 * <p>NOT {@code @Transactional}: each call must really commit for the race to be real. So the test snapshots the
 * seeds before each test (every column of the four {@code pay_structure} rows and the ids of every row of the six
 * Pay Structure child tables) and, after it, deletes every new row (children first), restores the
 * {@code pay_structure} columns exactly and asserts the database is back to the snapshot. It never touches
 * {@code payroll_rate}.</p>
 *
 * <p>Each thread signs in as the Super Admin inside itself (the SecurityContext is per thread) and calls the
 * Spring-proxied controller; both threads start together through a {@link CountDownLatch}.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class PayStructureConcurrencyIntegrationTest {

    /** The child tables, children first: the order rows must be deleted in. */
    private static final List<String> CHILD_TABLES = List.of(
            "pay_component_base_item",
            "pay_structure_component_statutory",
            "pay_structure_statutory_category",
            "pay_structure_component",
            "pay_structure_version",
            "pay_component");

    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private Snapshot before;
    private UUID superAdmin;
    private PayStructureTestClient client;

    /** Every column of the structure rows (by id) and the ids of every child-table row (by table). */
    private record Snapshot(Map<UUID, Map<String, Object>> structureRows, Map<String, Set<UUID>> childIds) {
    }

    @BeforeEach
    void snapshotTheSeedsAndSignIn() {
        before = snapshot();
        // A committed admin row: Activate stores who activated (activated_by references admin_user).
        superAdmin = PayStructureTestClient.saveSuperAdmin(adminUsers, passwordEncoder, "pay-structure-race",
                "Race Actor");
        client = new PayStructureTestClient(controller, structures, jwtAuthenticationConverter, superAdmin);
    }

    @AfterEach
    void restoreTheSeeds() {
        try {
            for (String table : CHILD_TABLES) {
                List<UUID> added = jdbc.queryForList("SELECT id FROM " + table, UUID.class).stream()
                        .filter(id -> !before.childIds().get(table).contains(id)).toList();
                for (UUID id : added) {
                    jdbc.update("DELETE FROM " + table + " WHERE id = ?", id);
                }
            }
            for (Map.Entry<UUID, Map<String, Object>> row : before.structureRows().entrySet()) {
                List<String> columns = row.getValue().keySet().stream().filter(c -> !c.equals("id")).toList();
                String sql = "UPDATE pay_structure SET "
                        + columns.stream().map(c -> c + " = ?").collect(Collectors.joining(", ")) + " WHERE id = ?";
                Object[] args = Stream.concat(columns.stream().map(row.getValue()::get), Stream.of(row.getKey()))
                        .toArray();
                jdbc.update(sql, args);
            }
        } finally {
            try {
                if (superAdmin != null) {
                    jdbc.update("DELETE FROM admin_user WHERE id = ?", superAdmin);
                }
            } finally {
                assertThat(snapshot()).as("atw_test is back at the seeds").isEqualTo(before);
            }
        }
    }

    private Snapshot snapshot() {
        Map<UUID, Map<String, Object>> rows = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM pay_structure ORDER BY id")) {
            rows.put((UUID) row.get("id"), new LinkedHashMap<>(row));
        }
        Map<String, Set<UUID>> ids = new LinkedHashMap<>();
        for (String table : CHILD_TABLES) {
            ids.put(table, new HashSet<>(jdbc.queryForList("SELECT id FROM " + table, UUID.class)));
        }
        return new Snapshot(rows, ids);
    }

    // ================================================================================================== the race

    /** What one thread got: its answer, or the exception it ended with. */
    private record Attempt<T>(T result, Throwable failure) {
        boolean succeeded() {
            return failure == null;
        }
    }

    /**
     * Runs both actions at the same moment, each in its own thread signed in as the Super Admin, and returns what
     * each got, in the order given.
     */
    private <T> List<Attempt<T>> race(Supplier<T> first, Supplier<T> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Supplier<T> action : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return client.asSuperAdmin(action);
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).as("both threads ready").isTrue();
            go.countDown();
            List<Attempt<T>> attempts = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    attempts.add(new Attempt<>(future.get(60, TimeUnit.SECONDS), null));
                } catch (ExecutionException e) {
                    attempts.add(new Attempt<>(null, e.getCause()));
                }
            }
            return attempts;
        } finally {
            pool.shutdownNow();
        }
    }

    /** Exactly one attempt succeeded and the other is the 409 revision conflict; returns the winner's index. */
    private static int oneWonAndOneGot409(List<? extends Attempt<?>> attempts) {
        assertThat(attempts.stream().filter(Attempt::succeeded).count()).as("exactly one succeeds: %s", attempts)
                .isEqualTo(1);
        Attempt<?> loser = attempts.stream().filter(a -> !a.succeeded()).findFirst().orElseThrow();
        assertThat(loser.failure()).as("the other is a 409, never a 500").isInstanceOf(ConflictException.class)
                .hasMessage(DraftGuard.REVISION_CONFLICT);
        assertThat(((ConflictException) loser.failure()).getStatus()).isEqualTo(HttpStatus.CONFLICT);
        return attempts.get(0).succeeded() ? 0 : 1;
    }

    private UUID dailyId() {
        return client.structure(PayStructureType.DAILY).id();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    // ================================================================================================== scenarios

    /** (a) Two saves of the same component with the same revision: one is saved, the other is told to reload. */
    @Test
    void twoSavesWithTheSameRevision_oneSaves_theOtherGets409() throws Exception {
        UUID dailyId = dailyId();
        PayStructureVersionResponse draft = client.start(dailyId).draft();
        PayStructureVersionResponse.Component night = component(draft, ComponentKind.NIGHT_ALLOWANCE);
        long revision = client.revision(dailyId);
        assertThat(revision).isEqualTo(draft.revision());
        List<String> values = List.of("30", "40");

        List<Attempt<PayStructureDraftResponse>> attempts = race(
                () -> controller.updateComponent(dailyId, night.componentId(), PayStructureTestClient.Form.from(night)
                        .value(values.get(0)).limits("0", "100").update(revision)).data(),
                () -> controller.updateComponent(dailyId, night.componentId(), PayStructureTestClient.Form.from(night)
                        .value(values.get(1)).limits("0", "100").update(revision)).data());

        int winner = oneWonAndOneGot409(attempts);
        PayStructureVersionResponse.Component saved = component(client.draftOf(dailyId),
                ComponentKind.NIGHT_ALLOWANCE);
        assertThat(saved.value()).as("the draft holds the winner's value").isEqualByComparingTo(values.get(winner));
        assertThat(component(attempts.get(winner).result().draft(), ComponentKind.NIGHT_ALLOWANCE).value())
                .isEqualByComparingTo(values.get(winner));
        assertThat(client.revision(dailyId)).as("moved by exactly 1").isEqualTo(revision + 1);
    }

    /** (b) Two Activates with the same revision: one activates, the other gets 409; one new ACTIVE version. */
    @Test
    void twoActivatesWithTheSameRevision_oneActivates_theOtherGets409() throws Exception {
        UUID dailyId = dailyId();
        client.start(dailyId);
        long revision = client.revision(dailyId);
        long activeBefore = count("SELECT count(*) FROM pay_structure_version WHERE pay_structure_id = ? "
                + "AND state = 'ACTIVE'", dailyId);
        LocalDate from = today().plusDays(1);

        List<Attempt<PayStructureDraftResponse>> attempts = race(
                () -> controller.activate(dailyId, new PayStructureActivateRequest(from, "Race one", revision)).data(),
                () -> controller.activate(dailyId, new PayStructureActivateRequest(from, "Race two", revision)).data());

        int winner = oneWonAndOneGot409(attempts);
        assertThat(attempts.get(winner).result().draft().state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(count("SELECT count(*) FROM pay_structure_version WHERE pay_structure_id = ? AND state = 'ACTIVE'",
                dailyId)).as("exactly one new ACTIVE version").isEqualTo(activeBefore + 1);
        assertThat(count("SELECT count(*) FROM pay_structure_version WHERE pay_structure_id = ? AND state = 'DRAFT'",
                dailyId)).isZero();
        assertThat(count("SELECT count(*) FROM pay_structure_version WHERE pay_structure_id = ? AND state = 'ACTIVE' "
                + "AND effective_from = ? AND activated_by = ?", dailyId, from, superAdmin)).isEqualTo(1);
        assertThat(client.revision(dailyId)).isEqualTo(revision + 1);
    }

    /** (c) Two Start a draft at the same moment: one draft, one 409, never the one-draft index's 500. */
    @Test
    void twoStartsAtTheSameMoment_oneDraft_theOtherGets409() throws Exception {
        UUID dailyId = dailyId();
        long revision = client.revision(dailyId);
        assertThat(count("SELECT count(*) FROM pay_structure_version WHERE pay_structure_id = ? AND state = 'DRAFT'",
                dailyId)).isZero();

        List<Attempt<PayStructureDraftResponse>> attempts = race(
                () -> controller.startDraft(dailyId, new PayStructureRevisionRequest(revision)).data(),
                () -> controller.startDraft(dailyId, new PayStructureRevisionRequest(revision)).data());

        int winner = oneWonAndOneGot409(attempts);
        PayStructureVersionResponse draft = attempts.get(winner).result().draft();
        assertThat(draft.state()).isEqualTo(PayStructureVersionState.DRAFT);
        assertThat(count("SELECT count(*) FROM pay_structure_version WHERE pay_structure_id = ? AND state = 'DRAFT'",
                dailyId)).as("exactly one draft").isEqualTo(1);
        assertThat(client.structure(PayStructureType.DAILY).draft().versionId()).isEqualTo(draft.versionId());
        assertThat(client.revision(dailyId)).isEqualTo(revision + 1);
    }

    /**
     * (d) A refused write, each in its own real transaction (review P1/T2): DraftGuard bumps the revision before the
     * rules run, and the refusal must roll that bump back with everything else. Otherwise every other admin with the
     * draft open would get a false 409 after someone's refused Save.
     */
    @Test
    void aRefusedWrite_rollsItsRevisionBumpBack() {
        UUID dailyId = dailyId();
        client.start(dailyId);
        long revision = client.revision(dailyId);
        Map<String, Object> rowBefore = jdbc.queryForMap("SELECT * FROM pay_structure WHERE id = ?", dailyId);

        Throwable pastDate = catchThrowable(() -> client.asSuperAdmin(() -> controller.activate(dailyId,
                new PayStructureActivateRequest(today().minusDays(1), null, revision))));
        assertThat(pastDate).as("a rule refusal after the bump").isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Effective date must be today or later");
        Throwable secondDraft = catchThrowable(() -> client.asSuperAdmin(() -> controller.startDraft(dailyId,
                new PayStructureRevisionRequest(revision))));
        assertThat(secondDraft).as("a 409 after the bump").isInstanceOf(ConflictException.class)
                .hasMessage(DraftGuard.DRAFT_EXISTS);

        assertThat(client.revision(dailyId)).as("both bumps rolled back").isEqualTo(revision);
        assertThat(jdbc.queryForMap("SELECT * FROM pay_structure WHERE id = ?", dailyId))
                .as("updated_at / updated_by untouched too").isEqualTo(rowBefore);
        assertThat(count("SELECT count(*) FROM pay_structure_version WHERE pay_structure_id = ? AND state = 'DRAFT'",
                dailyId)).as("the draft is still there, not activated").isEqualTo(1);
    }
}
