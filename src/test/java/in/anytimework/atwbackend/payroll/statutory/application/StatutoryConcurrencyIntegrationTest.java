package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two Super Admins saving at the same moment. Row names must be unique across ALL categories, which no database
 * constraint can enforce; the statutory write lock makes the second save wait, see the first one's row, and be
 * refused. NOT {@code @Transactional} (each save must really commit), so the rows it creates are deleted after.
 */
@SpringBootTest
@ActiveProfiles("test")
class StatutoryConcurrencyIntegrationTest {

    @Autowired
    private StatutoryService service;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private final List<String> createdCodes = new ArrayList<>();

    @AfterEach
    void deleteWhatThisTestCreated() {
        for (String code : createdCodes) {
            jdbc.update("DELETE FROM statutory_component_rate WHERE statutory_category_version_id IN "
                    + "(SELECT v.id FROM statutory_category_version v JOIN statutory_category c "
                    + "ON c.id = v.statutory_category_id WHERE c.code = ?)", code);
            jdbc.update("DELETE FROM statutory_category_version WHERE statutory_category_id IN "
                    + "(SELECT id FROM statutory_category WHERE code = ?)", code);
            jdbc.update("DELETE FROM statutory_component WHERE statutory_category_id IN "
                    + "(SELECT id FROM statutory_category WHERE code = ?)", code);
            jdbc.update("DELETE FROM statutory_category WHERE code = ?", code);
        }
    }

    private CreateStatutoryCategoryCommand command(String code, String name, String rowName) {
        StatutorySnapshot.Row row = new StatutorySnapshot.Row(null, rowName, PaidBy.COMPANY, "Not in any file", true,
                new BigDecimal("1"), null, null, null, StatutoryRounding.UP);
        StatutoryProposal first = new StatutoryProposal(LocalDate.now(clock).plusDays(10), false, "Race test",
                new StatutorySnapshot(true, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, false, List.of(row)));
        return new CreateStatutoryCategoryCommand(code, name, first);
    }

    @Test
    void twoNewCategoriesUsingTheSameRowName_atTheSameMoment_onlyOneIsSaved() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String codeA = "RACE_A_" + suffix;
        String codeB = "RACE_B_" + suffix;
        createdCodes.add(codeA);
        createdCodes.add(codeB);
        String sharedRowName = "Race Row " + suffix;

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<StatutoryChangeResult> a = pool.submit(() -> {
                start.await();
                return service.createCategory(command(codeA, "Race A " + suffix, sharedRowName));
            });
            Future<StatutoryChangeResult> b = pool.submit(() -> {
                start.await();
                return service.createCategory(command(codeB, "Race B " + suffix, sharedRowName));
            });
            start.countDown();

            int saved = 0;
            int refused = 0;
            for (Future<StatutoryChangeResult> future : List.of(a, b)) {
                try {
                    future.get(60, TimeUnit.SECONDS);
                    saved++;
                } catch (ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOf(BusinessRuleException.class)
                            .hasMessageContaining("already used by a row in Race ");
                    refused++;
                }
            }

            assertThat(saved).isEqualTo(1);
            assertThat(refused).isEqualTo(1);
            Integer rowsWithTheName = jdbc.queryForObject(
                    "SELECT count(*) FROM statutory_component_rate WHERE name = ?", Integer.class, sharedRowName);
            assertThat(rowsWithTheName).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
