package in.anytimework.atwbackend.payroll.changenotice;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChange;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeStatus;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeWorker;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeWorkerRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository.PeriodHead;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The schema V89 ({@code V89__vacancy_pay_change.sql}, payroll redesign step 2e) leaves on the real database, read from
 * the catalog and proven with rows:
 *
 * <ul>
 *   <li>{@code vacancy_pay_change}: one saved move or lock break, with its CHECKs (MOVE or LOCK_BREAK, never PUBLISH;
 *       VACANCY or TYPE; the four vacancy types; SAVED, the default, or CANCELLED; a vacancy exactly for scope VACANCY;
 *       a version exactly for a MOVE; a lock break for one vacancy only; a reason that isn't blank; at least one
 *       vacancy changed and no negative count; a cancel time and reason exactly when CANCELLED), its partial index on
 *       the vacancy, its RESTRICT links to the vacancy and the version, and its SET NULL links to the two admins.</li>
 *   <li>{@code vacancy_pay_structure.vacancy_pay_change_id}: a MOVE or LOCK_BREAK period names its change and a
 *       PUBLISH period none; a change that still has periods can't be deleted; the partial index.</li>
 *   <li>{@code vacancy_pay_change_worker}: one row per change, vacancy and worker; RESTRICT links to the change and
 *       the vacancy; a deleted worker takes their rows along (CASCADE); the index on the worker.</li>
 *   <li>{@code payroll_change_notice}: the re-created source-kind CHECK takes VACANCY_PAY_CHANGE and still refuses
 *       other names; the source columns' comments name the new source.</li>
 *   <li>The entities and repositories that write these rows: they map the columns, refuse what the CHECKs refuse, and
 *       read, count, lock and delete the way the step 2e services need.</li>
 *   <li>V90's two indexes ({@code V90__vacancy_pay_change_indexes.sql}): {@code payroll_credit}'s period column (the
 *       foreign key's check when a cancel deletes periods) and {@code vacancy_pay_change_worker}'s vacancy.</li>
 * </ul>
 *
 * <p>Each refused row breaks only the rule it is about (PostgreSQL reports the first CHECK that fails, in the order of
 * their names). Every row, the vacancy, worker, admin and Pay Structure version they point at included, is written
 * inside a transaction that is always rolled back, so this test commits nothing and leaves nothing to clean up.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class V89MigrationIntegrationTest {

    /** PostgreSQL's SQL states for a broken CHECK and a duplicate unique key. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";
    /** A delete a RESTRICT foreign key refuses: restrict_violation, or foreign_key_violation on some servers. */
    private static final List<String> RESTRICTED_DELETE = List.of("23001", "23503");

    private static final String CHANGE = "vacancy_pay_change";
    private static final String CHANGE_WORKER = "vacancy_pay_change_worker";
    private static final String PERIOD = "vacancy_pay_structure";
    private static final String NOTICE = "payroll_change_notice";
    private static final LocalDate MARCH_1 = LocalDate.of(2027, 3, 1);
    private static final LocalDate APRIL_1 = LocalDate.of(2027, 4, 1);
    private static final LocalDate MAY_1 = LocalDate.of(2027, 5, 1);
    private static final String REASON = "Move to version 2";
    private static final String CANCEL_REASON = "Saved for the wrong date";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private VacancyPayChangeRepository changes;
    @Autowired
    private VacancyPayChangeWorkerRepository changeWorkers;
    @Autowired
    private VacancyPayStructureRepository periods;

    // ================================================================================================= the catalog

    @Test
    void theNewTablesAndColumn_haveTheirTypesAndNullability() {
        assertColumn(CHANGE, "id", "uuid", null, false);
        assertColumn(CHANGE, "change_kind", "character varying", 20, false);
        assertColumn(CHANGE, "scope", "character varying", 20, false);
        assertColumn(CHANGE, "vacancy_type", "character varying", 20, false);
        assertColumn(CHANGE, "vacancy_id", "uuid", null, true);
        assertColumn(CHANGE, "pay_structure_version_id", "uuid", null, true);
        assertColumn(CHANGE, "effective_from", "date", null, false);
        assertColumn(CHANGE, "reason", "character varying", 500, false);
        assertColumn(CHANGE, "changed_by_admin_id", "uuid", null, true);
        assertColumn(CHANGE, "vacancies_changed", "integer", null, false);
        assertColumn(CHANGE, "vacancies_skipped", "integer", null, false);
        assertColumn(CHANGE, "workers_to_notify", "integer", null, false);
        assertColumn(CHANGE, "details", "jsonb", null, false);
        assertColumn(CHANGE, "status", "character varying", 20, false);
        assertColumn(CHANGE, "cancelled_at", "timestamp with time zone", null, true);
        assertColumn(CHANGE, "cancelled_by_admin_id", "uuid", null, true);
        assertColumn(CHANGE, "cancel_reason", "character varying", 500, true);
        assertAuditColumns(CHANGE);

        assertColumn(CHANGE_WORKER, "id", "uuid", null, false);
        assertColumn(CHANGE_WORKER, "vacancy_pay_change_id", "uuid", null, false);
        assertColumn(CHANGE_WORKER, "vacancy_id", "uuid", null, false);
        assertColumn(CHANGE_WORKER, "worker_id", "uuid", null, false);
        assertAuditColumns(CHANGE_WORKER);

        assertColumn(PERIOD, "vacancy_pay_change_id", "uuid", null, true);
    }

    /** A change is SAVED unless it says otherwise; nothing else of the new columns has a default. */
    @Test
    void theDefaults_areThere_soANewChangeIsSaved() {
        assertDefault(CHANGE, "status", "'SAVED'::character varying");
        assertDefault(CHANGE, "cancelled_at", null);
        assertDefault(CHANGE, "details", null);
        assertDefault(PERIOD, "vacancy_pay_change_id", null);

        Map<String, Object> saved = rolledBack(() -> {
            UUID id = savedChange(fixture(), row -> row.put("status", null));
            return jdbc.queryForMap("SELECT status, version, created_by, created_at FROM vacancy_pay_change "
                    + "WHERE id = ?", id);
        });
        assertThat(saved.get("status")).isEqualTo("SAVED");
        assertThat(saved.get("version")).isEqualTo(0L);
        assertThat(saved.get("created_by")).isEqualTo("system");
        assertThat(saved.get("created_at")).isNotNull();
    }

    @Test
    void theKeysAndIndexes_areThere() {
        assertThat(constraintDefinition(CHANGE_WORKER, "uq_vacancy_pay_change_worker"))
                .containsExactly("UNIQUE (vacancy_pay_change_id, vacancy_id, worker_id)");
        assertThat(single(indexDefinition(CHANGE, "idx_vacancy_pay_change_vacancy")))
                .contains("(vacancy_id)").contains("WHERE (vacancy_id IS NOT NULL)");
        assertThat(single(indexDefinition(PERIOD, "idx_vacancy_pay_structure_change")))
                .contains("(vacancy_pay_change_id)").contains("WHERE (vacancy_pay_change_id IS NOT NULL)");
        assertThat(single(indexDefinition(CHANGE_WORKER, "idx_vacancy_pay_change_worker_worker")))
                .contains("(worker_id)").doesNotContain("WHERE");
        assertThat(single(constraintDefinition(PERIOD, "chk_vacancy_pay_structure_change_link")))
                .contains("'PUBLISH'").contains("vacancy_pay_change_id IS NULL");

        assertThat(foreignKeyDeleteRules(CHANGE, "vacancy")).as("RESTRICT").containsExactly("r");
        assertThat(foreignKeyDeleteRules(CHANGE, "pay_structure_version")).as("RESTRICT").containsExactly("r");
        assertThat(foreignKeyDeleteRules(CHANGE, "admin_user")).as("SET NULL, saver and canceller")
                .containsExactly("n", "n");
        assertThat(foreignKeyDeleteRules(PERIOD, CHANGE)).as("RESTRICT").containsExactly("r");
        assertThat(foreignKeyDeleteRules(CHANGE_WORKER, CHANGE)).as("RESTRICT").containsExactly("r");
        assertThat(foreignKeyDeleteRules(CHANGE_WORKER, "vacancy")).as("RESTRICT").containsExactly("r");
        assertThat(foreignKeyDeleteRules(CHANGE_WORKER, "worker")).as("CASCADE").containsExactly("c");
    }

    @Test
    void v90_indexesTheColumnsTheForeignKeyChecksRead() {
        assertThat(single(indexDefinition("payroll_credit", "idx_payroll_credit_vacancy_pay_structure")))
                .contains("(vacancy_pay_structure_id)").doesNotContain("WHERE");
        assertThat(single(indexDefinition(CHANGE_WORKER, "idx_vacancy_pay_change_worker_vacancy")))
                .contains("(vacancy_id)").doesNotContain("WHERE");
    }

    @Test
    void theNewTablesAndColumns_areExplained_andTheNoticeNamesTheNewSource() {
        assertThat(tableComment(CHANGE)).isNotBlank();
        assertThat(tableComment(CHANGE_WORKER)).isNotBlank();
        for (String column : List.of("change_kind", "scope", "vacancy_type", "vacancy_id", "pay_structure_version_id",
                "effective_from", "reason", "changed_by_admin_id", "vacancies_changed", "vacancies_skipped",
                "workers_to_notify", "details", "status", "cancelled_at", "cancelled_by_admin_id", "cancel_reason")) {
            assertThat(columnComment(CHANGE, column)).as(CHANGE + "." + column).isNotBlank();
        }
        for (String column : List.of("vacancy_pay_change_id", "vacancy_id", "worker_id")) {
            assertThat(columnComment(CHANGE_WORKER, column)).as(CHANGE_WORKER + "." + column).isNotBlank();
        }
        assertThat(columnComment(PERIOD, "vacancy_pay_change_id")).isNotBlank();
        assertThat(columnComment(NOTICE, "source_kind")).contains("VACANCY_PAY_CHANGE").contains("vacancy_pay_change");
        assertThat(columnComment(NOTICE, "source_id")).contains("VACANCY_PAY_CHANGE").contains("vacancy_pay_change");
    }

    // ================================================================================================ the checks

    @Test
    void aChange_breaksEachCheckOnItsOwn() {
        // Publishing is not a change (a PUBLISH row without a version breaks nothing else).
        assertChangeRefusedBy("chk_vacancy_pay_change_kind", row -> {
            row.put("change_kind", "PUBLISH");
            row.put("pay_structure_version_id", null);
        });
        assertChangeRefusedBy("chk_vacancy_pay_change_scope", row -> {
            row.put("scope", "COMPANY");
            row.put("vacancy_id", null);
        });
        assertChangeRefusedBy("chk_vacancy_pay_change_vacancy_type", row -> row.put("vacancy_type", "WEEKLY"));
        assertChangeRefusedBy("chk_vacancy_pay_change_status", row -> row.put("status", "PENDING"));
        // Scope VACANCY without its vacancy, and scope TYPE naming one.
        assertChangeRefusedBy("chk_vacancy_pay_change_scope_vacancy", row -> row.put("vacancy_id", null));
        assertChangeRefusedBy("chk_vacancy_pay_change_scope_vacancy", row -> row.put("scope", "TYPE"));
        // A move without its target version, and a lock break naming one.
        assertChangeRefusedBy("chk_vacancy_pay_change_target", row -> row.put("pay_structure_version_id", null));
        assertChangeRefusedBy("chk_vacancy_pay_change_target", row -> row.put("change_kind", "LOCK_BREAK"));
        assertChangeRefusedBy("chk_vacancy_pay_change_lock_break_scope", row -> {
            row.put("change_kind", "LOCK_BREAK");
            row.put("scope", "TYPE");
            row.put("vacancy_id", null);
            row.put("pay_structure_version_id", null);
        });
        assertChangeRefusedBy("chk_vacancy_pay_change_reason", row -> row.put("reason", "   "));
        assertChangeRefusedBy("chk_vacancy_pay_change_counts", row -> row.put("vacancies_changed", 0));
        assertChangeRefusedBy("chk_vacancy_pay_change_counts", row -> row.put("vacancies_skipped", -1));
        assertChangeRefusedBy("chk_vacancy_pay_change_counts", row -> row.put("workers_to_notify", -1));
        // CANCELLED without a time; a time on a SAVED change; CANCELLED without a reason, or with a blank one; a
        // reason on a SAVED change.
        assertChangeRefusedBy("chk_vacancy_pay_change_cancelled", row -> {
            row.put("status", "CANCELLED");
            row.put("cancel_reason", CANCEL_REASON);
        });
        assertChangeRefusedBy("chk_vacancy_pay_change_cancelled",
                row -> row.put("cancelled_at", Timestamp.from(Instant.now())));
        assertChangeRefusedBy("chk_vacancy_pay_change_cancelled", row -> {
            row.put("status", "CANCELLED");
            row.put("cancelled_at", Timestamp.from(Instant.now()));
        });
        assertChangeRefusedBy("chk_vacancy_pay_change_cancelled", row -> {
            row.put("status", "CANCELLED");
            row.put("cancelled_at", Timestamp.from(Instant.now()));
            row.put("cancel_reason", "   ");
        });
        assertChangeRefusedBy("chk_vacancy_pay_change_cancelled", row -> row.put("cancel_reason", CANCEL_REASON));
    }

    @Test
    void theAllowedChanges_breakNoRule() {
        assertAllowed(() -> {
            Fixture f = fixture();
            savedChange(f, row -> { });
            savedChange(f, row -> {
                row.put("scope", "TYPE");
                row.put("vacancy_id", null);
                row.put("vacancy_type", "SALARY");
                row.put("vacancies_changed", 12);
                row.put("vacancies_skipped", 3);
                row.put("workers_to_notify", 40);
                row.put("details", new Json("{\"changed\": [], \"skipped\": []}"));
            });
            savedChange(f, row -> {
                row.put("change_kind", "LOCK_BREAK");
                row.put("pay_structure_version_id", null);
                row.put("workers_to_notify", 2);
            });
            savedChange(f, row -> {
                row.put("status", "CANCELLED");
                row.put("cancelled_at", Timestamp.from(Instant.now()));
                row.put("cancelled_by_admin_id", f.admin());
                row.put("cancel_reason", CANCEL_REASON);
            });
            savedChange(f, row -> {
                row.put("vacancy_type", "HOURLY");
                row.put("changed_by_admin_id", null);
            });
            savedChange(f, row -> row.put("vacancy_type", "PIECE_RATE"));
        });
    }

    @Test
    void aPeriod_namesItsChange_exactlyWhenItIsAMoveOrALockBreak() {
        assertRefusedBy("chk_vacancy_pay_structure_change_link", () -> {
            Fixture f = fixture();
            insert(PERIOD, period(f, "MOVE", APRIL_1, null));
        });
        assertRefusedBy("chk_vacancy_pay_structure_change_link", () -> {
            Fixture f = fixture();
            insert(PERIOD, period(f, "LOCK_BREAK", APRIL_1, null));
        });
        assertRefusedBy("chk_vacancy_pay_structure_change_link", () -> {
            Fixture f = fixture();
            UUID change = savedChange(f, row -> { });
            insert(PERIOD, period(f, "PUBLISH", MARCH_1, change));
        });
        assertAllowed(() -> {
            Fixture f = fixture();
            UUID move = savedChange(f, row -> { });
            UUID lockBreak = savedChange(f, row -> {
                row.put("change_kind", "LOCK_BREAK");
                row.put("pay_structure_version_id", null);
                row.put("effective_from", MAY_1);
            });
            insert(PERIOD, period(f, "PUBLISH", MARCH_1, null));
            insert(PERIOD, period(f, "MOVE", APRIL_1, move));
            insert(PERIOD, period(f, "LOCK_BREAK", MAY_1, lockBreak));
        });
    }

    @Test
    void aWorker_isListedOncePerChangeAndVacancy() {
        Throwable twice = catchThrowable(() -> inRolledBackTransaction(() -> {
            Fixture f = fixture();
            UUID change = savedChange(f, row -> row.put("workers_to_notify", 1));
            insert(CHANGE_WORKER, changeWorker(change, f.vacancy(), f.worker()));
            insert(CHANGE_WORKER, changeWorker(change, f.vacancy(), f.worker()));
        }));
        assertThat(serverError(twice).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(twice).getConstraint()).isEqualTo("uq_vacancy_pay_change_worker");

        assertAllowed(() -> {
            Fixture f = fixture();
            UUID first = savedChange(f, row -> row.put("workers_to_notify", 1));
            UUID later = savedChange(f, row -> {
                row.put("effective_from", MAY_1);
                row.put("workers_to_notify", 1);
            });
            insert(CHANGE_WORKER, changeWorker(first, f.vacancy(), f.worker()));
            insert(CHANGE_WORKER, changeWorker(later, f.vacancy(), f.worker()));
        });
    }

    // ========================================================================================== the foreign keys

    @Test
    void aVacancyVersionOrChangeStillNamed_cantBeDeleted() {
        assertDeleteRefused(CHANGE, "vacancy", f -> {
            savedChange(f, row -> { });
            return () -> jdbc.update("DELETE FROM vacancy WHERE id = ?", f.vacancy());
        });
        assertDeleteRefused(CHANGE, "pay_structure_version", f -> {
            savedChange(f, row -> {
                row.put("scope", "TYPE");
                row.put("vacancy_id", null);
            });
            return () -> jdbc.update("DELETE FROM pay_structure_version WHERE id = ?", f.version());
        });
        assertDeleteRefused(PERIOD, CHANGE, f -> {
            UUID change = savedChange(f, row -> { });
            insert(PERIOD, period(f, "MOVE", APRIL_1, change));
            return () -> jdbc.update("DELETE FROM vacancy_pay_change WHERE id = ?", change);
        });
        assertDeleteRefused(CHANGE_WORKER, CHANGE, f -> {
            UUID change = savedChange(f, row -> row.put("workers_to_notify", 1));
            insert(CHANGE_WORKER, changeWorker(change, f.vacancy(), f.worker()));
            return () -> jdbc.update("DELETE FROM vacancy_pay_change WHERE id = ?", change);
        });
        assertDeleteRefused(CHANGE_WORKER, "vacancy", f -> {
            UUID change = savedChange(f, row -> {
                row.put("scope", "TYPE");
                row.put("vacancy_id", null);
                row.put("workers_to_notify", 1);
            });
            insert(CHANGE_WORKER, changeWorker(change, f.vacancy(), f.worker()));
            return () -> jdbc.update("DELETE FROM vacancy WHERE id = ?", f.vacancy());
        });
    }

    /** Deleting the admin who saved a change, then the one who cancelled it, clears each link and keeps the rest. */
    @Test
    void aDeletedAdmin_isClearedFromTheChange_whichKeepsTheRest() {
        List<Map<String, Object>> after = rolledBack(() -> {
            Fixture f = fixture();
            UUID canceller = admin();
            UUID id = savedChange(f, row -> {
                row.put("status", "CANCELLED");
                row.put("cancelled_at", Timestamp.from(Instant.now()));
                row.put("cancelled_by_admin_id", canceller);
                row.put("cancel_reason", CANCEL_REASON);
            });
            String read = "SELECT changed_by_admin_id, cancelled_by_admin_id, status, cancel_reason "
                    + "FROM vacancy_pay_change WHERE id = ?";
            jdbc.update("DELETE FROM admin_user WHERE id = ?", f.admin());
            Map<String, Object> saverDeleted = jdbc.queryForMap(read, id);
            jdbc.update("DELETE FROM admin_user WHERE id = ?", canceller);
            return List.of(saverDeleted, jdbc.queryForMap(read, id));
        });
        assertThat(after.get(0).get("changed_by_admin_id")).as("the saver, deleted").isNull();
        assertThat(after.get(0).get("cancelled_by_admin_id")).as("the canceller, still there").isNotNull();
        assertThat(after.get(1).get("cancelled_by_admin_id")).as("the canceller, deleted").isNull();
        assertThat(after.get(1).get("status")).isEqualTo("CANCELLED");
        assertThat(after.get(1).get("cancel_reason")).as("the cancel stays explained").isEqualTo(CANCEL_REASON);
    }

    @Test
    void aDeletedWorker_takesTheirRowsAlong_andTheChangeStays() {
        List<Long> counts = rolledBack(() -> {
            Fixture f = fixture();
            UUID change = savedChange(f, row -> row.put("workers_to_notify", 1));
            insert(CHANGE_WORKER, changeWorker(change, f.vacancy(), f.worker()));
            String workerRows = "SELECT count(*) FROM vacancy_pay_change_worker WHERE worker_id = ?";
            long before = count(workerRows, f.worker());
            jdbc.update("DELETE FROM worker WHERE id = ?", f.worker());
            return List.of(before, count(workerRows, f.worker()),
                    count("SELECT count(*) FROM vacancy_pay_change WHERE id = ?", change));
        });
        assertThat(counts).as("the worker's rows before and after, and the change").containsExactly(1L, 0L, 1L);
    }

    // ============================================================================================ the notices

    @Test
    void theSourceKindCheck_takesAVacancyPayChange_andStillRefusesOtherNames() {
        assertThat(single(constraintDefinition(NOTICE, "chk_payroll_change_notice_source_kind")))
                .contains("'STATUTORY_VERSION'", "'PAYROLL_SETTING'", "'MINIMUM_WAGE_RATE'", "'VACANCY_PAY_CHANGE'");
        assertAllowed(() -> {
            UUID change = UUID.randomUUID();
            insert(NOTICE, notice(row -> {
                row.put("source_kind", "VACANCY_PAY_CHANGE");
                row.put("source_id", change);
                row.put("title", "Pay terms change: Daily Pay Structure version 2");
            }));
            insert(NOTICE, notice(row -> {
                row.put("source_kind", "VACANCY_PAY_CHANGE");
                row.put("source_id", change);
                row.put("notice_kind", "WITHDRAWN");
            }));
            insert(NOTICE, notice(row -> row.put("source_kind", "STATUTORY_VERSION")));
            insert(NOTICE, notice(row -> row.put("source_kind", "PAYROLL_SETTING")));
            insert(NOTICE, notice(row -> row.put("source_kind", "MINIMUM_WAGE_RATE")));
        });
        assertRefusedBy("chk_payroll_change_notice_source_kind",
                () -> insert(NOTICE, notice(row -> row.put("source_kind", "VACANCY"))));
    }

    // ======================================================================== the entities and the repositories

    /**
     * A change, its period and its worker written through the entities pass every CHECK; the period heads come oldest
     * first with their kinds; a change's periods and workers are found and counted; the lock is taken; deleting the
     * change's periods takes their values along and leaves the publish period; and the cancelled change passes the
     * cancel CHECK.
     */
    @Test
    void theRepositories_writeAChangeWithItsPeriodAndWorker_andACancelDeletesThePeriod() {
        inRolledBackTransaction(() -> {
            Fixture f = fixture();
            changes.lockChanges();

            VacancyPayChange change = changes.saveAndFlush(VacancyPayChange.saved(VacancyPayChangeKind.MOVE,
                    VacancyPayChangeScope.VACANCY, PayStructureType.DAILY, f.vacancy(), f.version(), APRIL_1,
                    "  " + REASON + "  ", f.admin(), 1, 0, 1, "{\"changed\": [], \"skipped\": []}"));
            assertThat(change.getStatus()).isEqualTo(VacancyPayChangeStatus.SAVED);
            assertThat(change.isCancelled()).isFalse();
            assertThat(change.getReason()).as("stored trimmed").isEqualTo(REASON);

            VacancyPayStructure published = periods.saveAndFlush(VacancyPayStructure.published(f.vacancy(),
                    f.version(), MARCH_1, f.admin(), "{}"));
            VacancyPayStructure moved = periods.saveAndFlush(VacancyPayStructure.changed(f.vacancy(), f.version(),
                    APRIL_1, VacancyPayChangeKind.MOVE, " " + REASON + " ", f.admin(), "{\"quoted\": true}",
                    change.getId()));
            assertThat(published.getVacancyPayChangeId()).isNull();
            assertThat(moved.getVacancyPayChangeId()).isEqualTo(change.getId());
            assertThat(moved.getReason()).as("stored trimmed").isEqualTo(REASON);
            jdbc.update("INSERT INTO vacancy_pay_component_value (id, vacancy_pay_structure_id, pay_component_id, "
                    + "value) VALUES (?, ?, ?, ?)", UUID.randomUUID(), moved.getId(), anyPayComponent(),
                    new BigDecimal("10.0000"));

            assertThat(periods.findPeriodHeadsByVacancyIdIn(List.of(f.vacancy())))
                    .as("every period of the vacancy, oldest first")
                    .extracting(PeriodHead::getId, PeriodHead::getVacancyId, PeriodHead::getEffectiveFrom,
                            PeriodHead::getPayStructureVersionId, PeriodHead::getChangeKind)
                    .containsExactly(
                            tuple(published.getId(), f.vacancy(), MARCH_1, f.version(), VacancyPayChangeKind.PUBLISH),
                            tuple(moved.getId(), f.vacancy(), APRIL_1, f.version(), VacancyPayChangeKind.MOVE));
            assertThat(periods.findByVacancyPayChangeId(change.getId())).extracting(VacancyPayStructure::getId)
                    .containsExactly(moved.getId());

            changeWorkers.saveAndFlush(new VacancyPayChangeWorker(change.getId(), f.vacancy(), f.worker()));
            assertThat(changeWorkers.findByVacancyPayChangeId(change.getId())).singleElement().satisfies(w -> {
                assertThat(w.getVacancyId()).isEqualTo(f.vacancy());
                assertThat(w.getWorkerId()).isEqualTo(f.worker());
            });
            assertThat(changeWorkers.countByVacancyPayChangeId(change.getId())).isOne();

            assertThat(periods.deleteByVacancyPayChangeId(change.getId())).as("the change's one period").isOne();
            assertThat(count("SELECT count(*) FROM vacancy_pay_structure WHERE vacancy_id = ?", f.vacancy()))
                    .as("the publish period stays").isOne();
            assertThat(count("SELECT count(*) FROM vacancy_pay_component_value WHERE vacancy_pay_structure_id = ?",
                    moved.getId())).as("the period's values go with it").isZero();

            change.cancel(f.admin(), "  " + CANCEL_REASON + "  ", Instant.now());
            changes.saveAndFlush(change);
            Map<String, Object> cancelled = jdbc.queryForMap("SELECT status, cancel_reason, cancelled_by_admin_id, "
                    + "cancelled_at FROM vacancy_pay_change WHERE id = ?", change.getId());
            assertThat(cancelled.get("status")).isEqualTo("CANCELLED");
            assertThat(cancelled.get("cancel_reason")).as("stored trimmed").isEqualTo(CANCEL_REASON);
            assertThat(cancelled.get("cancelled_by_admin_id")).isEqualTo(f.admin());
            assertThat(cancelled.get("cancelled_at")).isNotNull();
        });
    }

    /** The factories and the cancel refuse, before any SQL runs, the rows the table's CHECKs would refuse. */
    @Test
    void theEntities_refuseTheRowsTheChecksRefuse() {
        UUID vacancyId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID changeId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        VacancyPayChangeKind move = VacancyPayChangeKind.MOVE;
        VacancyPayChangeKind lockBreak = VacancyPayChangeKind.LOCK_BREAK;
        VacancyPayChangeScope one = VacancyPayChangeScope.VACANCY;
        VacancyPayChangeScope type = VacancyPayChangeScope.TYPE;

        assertThat(saved(move, type, null, versionId, REASON, 12, 3, 40, "{}").getStatus())
                .isEqualTo(VacancyPayChangeStatus.SAVED);
        assertThat(saved(lockBreak, one, vacancyId, null, REASON, 1, 0, 2, "{}").getPayStructureVersionId()).isNull();
        assertThatThrownBy(() -> saved(VacancyPayChangeKind.PUBLISH, one, vacancyId, null, REASON, 1, 0, 0, "{}"))
                .as("publishing").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, null, versionId, REASON, 1, 0, 0, "{}"))
                .as("one vacancy, not named").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, type, vacancyId, versionId, REASON, 1, 0, 0, "{}"))
                .as("a type, naming a vacancy").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, vacancyId, null, REASON, 1, 0, 0, "{}"))
                .as("a move without its version").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(lockBreak, one, vacancyId, versionId, REASON, 1, 0, 0, "{}"))
                .as("a lock break naming a version").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(lockBreak, type, null, null, REASON, 1, 0, 0, "{}"))
                .as("a lock break for a type").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, vacancyId, versionId, "   ", 1, 0, 0, "{}"))
                .as("a blank reason").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, vacancyId, versionId, null, 1, 0, 0, "{}"))
                .as("no reason").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, vacancyId, versionId, "x".repeat(501), 1, 0, 0, "{}"))
                .as("a reason too long for the column").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, vacancyId, versionId, REASON, 0, 0, 0, "{}"))
                .as("no vacancy changed").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, vacancyId, versionId, REASON, 1, -1, 0, "{}"))
                .as("negative skips").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, vacancyId, versionId, REASON, 1, 0, -1, "{}"))
                .as("negative workers").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(move, one, vacancyId, versionId, REASON, 1, 0, 0, null))
                .as("no details").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> saved(null, one, vacancyId, versionId, REASON, 1, 0, 0, "{}"))
                .as("no kind").isInstanceOf(NullPointerException.class);

        VacancyPayChange change = saved(move, one, vacancyId, versionId, REASON, 1, 0, 0, "{}");
        assertThatThrownBy(() -> change.cancel(adminId, "   ", Instant.now()))
                .as("a cancel without a reason").isInstanceOf(IllegalArgumentException.class);
        assertThat(change.isCancelled()).as("a refused cancel changes nothing").isFalse();
        assertThat(change.getCancelReason()).isNull();
        Instant at = Instant.now();
        change.cancel(adminId, " " + CANCEL_REASON + " ", at);
        assertThat(change.isCancelled()).isTrue();
        assertThat(change.getStatus()).isEqualTo(VacancyPayChangeStatus.CANCELLED);
        assertThat(change.getCancelledAt()).isEqualTo(at);
        assertThat(change.getCancelledByAdminId()).isEqualTo(adminId);
        assertThat(change.getCancelReason()).isEqualTo(CANCEL_REASON);
        assertThatThrownBy(() -> change.cancel(adminId, "Again", Instant.now()))
                .as("cancelled twice").isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> VacancyPayStructure.changed(vacancyId, versionId, APRIL_1,
                VacancyPayChangeKind.PUBLISH, REASON, null, "{}", changeId))
                .as("a PUBLISH period from a change").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VacancyPayStructure.changed(vacancyId, versionId, APRIL_1, move, "   ", null, "{}",
                changeId)).as("a period without a reason").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VacancyPayStructure.changed(vacancyId, versionId, APRIL_1, lockBreak, REASON, null,
                "{}", null)).as("a period naming no change").isInstanceOf(IllegalArgumentException.class);
        VacancyPayStructure period = VacancyPayStructure.changed(vacancyId, versionId, APRIL_1, lockBreak,
                " " + REASON + " ", adminId, "{}", changeId);
        assertThat(period.getChangeKind()).isEqualTo(lockBreak);
        assertThat(period.getReason()).isEqualTo(REASON);
        assertThat(period.getVacancyPayChangeId()).isEqualTo(changeId);
        assertThat(VacancyPayStructure.published(vacancyId, versionId, MARCH_1, null, "{}").getVacancyPayChangeId())
                .isNull();
        assertThatThrownBy(() -> new VacancyPayChangeWorker(changeId, vacancyId, null))
                .as("a worker row naming no worker").isInstanceOf(NullPointerException.class);
    }

    // =================================================================================================== helpers

    /** The rows a test's changes point at, written inside its rolled-back transaction by {@link #fixture()}. */
    private record Fixture(UUID vacancy, UUID version, UUID admin, UUID worker) {
    }

    /** A JSON text, inserted as {@code CAST(? AS jsonb)}. */
    private record Json(String text) {
    }

    /**
     * A DAILY vacancy (with its own industry, company, address and designation), a worker, an admin and a DRAFT version
     * of a company's own Pay Structure (so no global structure is touched), all new; call it inside the rolled-back
     * transaction.
     */
    private Fixture fixture() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        UUID industry = UUID.randomUUID();
        jdbc.update("INSERT INTO industry (id, name, code) VALUES (?, ?, ?)", industry, "V89 IT Industry " + unique,
                "V89" + unique);
        UUID company = UUID.randomUUID();
        jdbc.update("INSERT INTO company (id, company_code, name, industry_id) VALUES (?, ?, ?, ?)", company,
                "V89" + unique, "V89 IT Co " + unique, industry);
        UUID address = UUID.randomUUID();
        jdbc.update("INSERT INTO company_address (id, company_id, address_type) VALUES (?, ?, 'BRANCH')", address,
                company);
        UUID designation = UUID.randomUUID();
        jdbc.update("INSERT INTO designation (id, name) VALUES (?, ?)", designation, "V89 IT Designation " + unique);
        UUID vacancy = UUID.randomUUID();
        jdbc.update("INSERT INTO vacancy (id, vacancy_code, company_id, company_address_id, designation_id, "
                + "vacancy_type, headcount_required, pay_rate, start_date, end_date, shift_start_time, shift_end_time, "
                + "payout_frequency) VALUES (?, ?, ?, ?, ?, 'DAILY', 1, ?, ?, ?, ?, ?, 'DAILY')", vacancy,
                "V89-" + unique, company, address, designation, new BigDecimal("500.00"), MARCH_1,
                LocalDate.of(2027, 12, 31), LocalTime.of(9, 0), LocalTime.of(18, 0));
        UUID worker = UUID.randomUUID();
        jdbc.update("INSERT INTO worker (id, worker_code, first_name, last_name, gender, mobile_number) "
                + "VALUES (?, ?, 'V89', 'Tester', 'MALE', ?)", worker, "V89" + unique, "V89" + unique);
        UUID structure = UUID.randomUUID();
        jdbc.update("INSERT INTO pay_structure (id, vacancy_type, company_id, name) VALUES (?, 'DAILY', ?, ?)",
                structure, company, "V89 IT structure " + unique);
        UUID version = UUID.randomUUID();
        jdbc.update("INSERT INTO pay_structure_version (id, pay_structure_id, version_no, state) "
                + "VALUES (?, ?, 1, 'DRAFT')", version, structure);
        return new Fixture(vacancy, version, admin(), worker);
    }

    /** A new active admin; call it inside the rolled-back transaction. */
    private UUID admin() {
        UUID admin = UUID.randomUUID();
        jdbc.update("INSERT INTO admin_user (id, email, password_hash, full_name, status) "
                + "VALUES (?, ?, 'x', 'V89 IT Admin', 'ACTIVE')", admin, "v89-" + admin + "@test.example");
        return admin;
    }

    /** Any Pay Structure component (V69 seeds them), for a period's value row. */
    private UUID anyPayComponent() {
        return jdbc.queryForObject("SELECT id FROM pay_component ORDER BY id LIMIT 1", UUID.class);
    }

    /** A SAVED move of the fixture's vacancy to the fixture's version, by its admin, with {@code edit} applied. */
    private static Map<String, Object> change(Fixture f, Consumer<Map<String, Object>> edit) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("change_kind", "MOVE");
        row.put("scope", "VACANCY");
        row.put("vacancy_type", "DAILY");
        row.put("vacancy_id", f.vacancy());
        row.put("pay_structure_version_id", f.version());
        row.put("effective_from", APRIL_1);
        row.put("reason", REASON);
        row.put("changed_by_admin_id", f.admin());
        row.put("vacancies_changed", 1);
        row.put("vacancies_skipped", 0);
        row.put("workers_to_notify", 0);
        row.put("details", new Json("{}"));
        row.put("status", "SAVED");
        row.put("cancelled_at", null);
        row.put("cancelled_by_admin_id", null);
        row.put("cancel_reason", null);
        edit.accept(row);
        return row;
    }

    /** Inserts {@link #change} and returns its id. */
    private UUID savedChange(Fixture f, Consumer<Map<String, Object>> edit) {
        Map<String, Object> row = change(f, edit);
        insert(CHANGE, row);
        return (UUID) row.get("id");
    }

    /** A period of the fixture's vacancy on its version; a PUBLISH period has no reason, the others one. */
    private static Map<String, Object> period(Fixture f, String changeKind, LocalDate from, UUID change) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("vacancy_id", f.vacancy());
        row.put("pay_structure_version_id", f.version());
        row.put("effective_from", from);
        row.put("change_kind", changeKind);
        row.put("reason", "PUBLISH".equals(changeKind) ? null : REASON);
        row.put("quote_snapshot", new Json("{}"));
        row.put("vacancy_pay_change_id", change);
        return row;
    }

    /** A worker row of {@code change} for the worker of {@code vacancy}. */
    private static Map<String, Object> changeWorker(UUID change, UUID vacancy, UUID worker) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("vacancy_pay_change_id", change);
        row.put("vacancy_id", vacancy);
        row.put("worker_id", worker);
        return row;
    }

    /** A PENDING CHANGE notice about a statutory version, with {@code edit} applied (as in V88's test). */
    private static Map<String, Object> notice(Consumer<Map<String, Object>> edit) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("source_kind", "STATUTORY_VERSION");
        row.put("source_id", UUID.randomUUID());
        row.put("notice_kind", "CHANGE");
        row.put("effective_from", APRIL_1);
        row.put("late_notice", false);
        row.put("title", "Statutory change: ESIC");
        row.put("status", "PENDING");
        row.put("companies_notified", 0);
        edit.accept(row);
        return row;
    }

    /** {@link VacancyPayChange#saved} on {@link #APRIL_1} for a DAILY vacancy, saved by nobody. */
    private static VacancyPayChange saved(VacancyPayChangeKind kind, VacancyPayChangeScope scope, UUID vacancyId,
                                          UUID versionId, String reason, int changed, int skipped, int workers,
                                          String details) {
        return VacancyPayChange.saved(kind, scope, PayStructureType.DAILY, vacancyId, versionId, APRIL_1, reason, null,
                changed, skipped, workers, details);
    }

    /**
     * Inserts the row's columns that have a value (a column with {@code null} is left out, so it gets its default); a
     * {@link Json} value goes in as JSONB.
     */
    private void insert(String table, Map<String, Object> row) {
        List<String> columns = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        row.forEach((column, value) -> {
            if (value != null) {
                columns.add(column);
                placeholders.add(value instanceof Json ? "CAST(? AS jsonb)" : "?");
                values.add(value instanceof Json json ? json.text() : value);
            }
        });
        String sql = "INSERT INTO " + table + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", placeholders) + ")";
        assertThat(jdbc.update(sql, values.toArray())).isOne();
    }

    /** Asserts that inserting a change of a new fixture, with {@code edit} applied, breaks exactly the CHECK named. */
    private void assertChangeRefusedBy(String constraint, Consumer<Map<String, Object>> edit) {
        assertRefusedBy(constraint, () -> insert(CHANGE, change(fixture(), edit)));
    }

    /** Asserts that {@code work} (rolled back) breaks exactly the CHECK {@code constraint}. */
    private void assertRefusedBy(String constraint, Runnable work) {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(work));
        assertThat(thrown).as(constraint).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(constraint).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).as("the rule that refused it").isEqualTo(constraint);
    }

    /** Asserts that {@code work} (rolled back) breaks no rule. */
    private void assertAllowed(Runnable work) {
        assertThatCode(() -> inRolledBackTransaction(work)).doesNotThrowAnyException();
    }

    /**
     * Asserts that the delete {@code scenario} sets up (on a new fixture) and returns is refused by {@code table}'s one
     * foreign key to {@code referenced} (rolled back).
     */
    private void assertDeleteRefused(String table, String referenced, Function<Fixture, Runnable> scenario) {
        List<String> foreignKeys = jdbc.queryForList("SELECT conname::text FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND contype = 'f' AND confrelid = ?::text::regclass",
                String.class, table, referenced);
        assertThat(foreignKeys).as(table + "'s link to " + referenced).hasSize(1);
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> scenario.apply(fixture()).run()));
        assertThat(thrown).as(referenced).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(referenced).isIn(RESTRICTED_DELETE);
        assertThat(serverError(thrown).getConstraint()).as(referenced).isEqualTo(foreignKeys.get(0));
    }

    /** The audit columns every table has (BaseEntity), with their defaults. */
    private void assertAuditColumns(String table) {
        assertColumn(table, "created_at", "timestamp with time zone", null, false);
        assertDefault(table, "created_at", "now()");
        assertColumn(table, "updated_at", "timestamp with time zone", null, false);
        assertDefault(table, "updated_at", "now()");
        assertColumn(table, "created_by", "character varying", 100, true);
        assertDefault(table, "created_by", "'system'::character varying");
        assertColumn(table, "updated_by", "character varying", 100, true);
        assertColumn(table, "version", "bigint", null, false);
        assertDefault(table, "version", "0");
    }

    /** Asserts the column's type, length (for text) and nullability in the application's schema. */
    private void assertColumn(String table, String column, String dataType, Integer maxLength, boolean nullable) {
        Map<String, Object> actual = jdbc.queryForMap("SELECT data_type, character_maximum_length, is_nullable "
                + "FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", table, column);
        assertThat(actual.get("data_type")).as(table + "." + column).isEqualTo(dataType);
        assertThat(actual.get("character_maximum_length")).as(table + "." + column + " length").isEqualTo(maxLength);
        assertThat(actual.get("is_nullable")).as(table + "." + column + " nullable").isEqualTo(nullable ? "YES" : "NO");
    }

    /** Asserts the column's default as the catalog prints it ({@code null} for none). */
    private void assertDefault(String table, String column, String expected) {
        String actual = jdbc.queryForObject("SELECT column_default FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", String.class, table,
                column);
        assertThat(actual).as(table + "." + column + " default").isEqualTo(expected);
    }

    /** The table's constraint {@code name} as {@code pg_get_constraintdef} prints it; empty when it is missing. */
    private List<String> constraintDefinition(String table, String name) {
        return jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND conname = ?", String.class, table, name);
    }

    /** The delete rules ({@code confdeltype}) of the table's foreign keys to {@code referenced}. */
    private List<String> foreignKeyDeleteRules(String table, String referenced) {
        return jdbc.queryForList("SELECT confdeltype::text FROM pg_constraint WHERE conrelid = ?::text::regclass "
                + "AND contype = 'f' AND confrelid = ?::text::regclass", String.class, table, referenced);
    }

    /** The definition of the table's index {@code name} ({@code pg_indexes}); empty when it is missing. */
    private List<String> indexDefinition(String table, String name) {
        return jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname = current_schema() "
                + "AND tablename = ? AND indexname = ?", String.class, table, name);
    }

    /** The table's comment; {@code null} when it has none. */
    private String tableComment(String table) {
        return jdbc.queryForObject("SELECT obj_description(?::text::regclass, 'pg_class')", String.class, table);
    }

    /** The column's comment; {@code null} when it has none. */
    private String columnComment(String table, String column) {
        return jdbc.queryForObject("SELECT col_description(a.attrelid, a.attnum) FROM pg_attribute a "
                + "WHERE a.attrelid = ?::text::regclass AND a.attname = ?", String.class, table, column);
    }

    private long count(String sql, Object... args) {
        Long count = jdbc.queryForObject(sql, Long.class, args);
        return count == null ? 0 : count;
    }

    /** Runs {@code work} in a new transaction that is rolled back at the end, and returns what it returned. */
    private <T> T rolledBack(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            status.setRollbackOnly();
            return work.get();
        });
    }

    /** Runs {@code work} in a new transaction that is rolled back at the end, whether it fails or not. */
    private void inRolledBackTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
        });
    }

    /** The one definition found (a missing constraint or index fails here). */
    private static String single(List<String> definitions) {
        assertThat(definitions).as("one definition").hasSize(1);
        return definitions.get(0);
    }

    /**
     * The PostgreSQL error behind {@code thrown}: its SQL state and constraint name, which (unlike the message text)
     * don't depend on the server's language.
     */
    private static ServerErrorMessage serverError(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
                return psql.getServerErrorMessage();
            }
        }
        throw new AssertionError("Expected a PostgreSQL error, got: " + thrown);
    }
}
