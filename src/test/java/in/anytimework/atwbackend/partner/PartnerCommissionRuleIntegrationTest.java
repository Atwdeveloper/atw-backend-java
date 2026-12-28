package in.anytimework.atwbackend.partner;

import in.anytimework.atwbackend.partner.application.CreatePartnerCommissionRuleCommand;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleService;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleView;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves, against the real local Postgres (Flyway-migrated, so V91 itself is exercised), the guarantees a
 * Mockito test cannot: V91's constraints really reject bad rows even when the service is bypassed, and
 * {@link PartnerCommissionRuleService#makeDefault}'s flush ordering really works with the one-default
 * partial unique index - including under concurrency.
 *
 * <p>The test database is shared and not rolled back between tests, so every test uses unique names and
 * never assumes which rule (if any) was the default before it ran.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class PartnerCommissionRuleIntegrationTest {

    @Autowired
    private PartnerCommissionRuleService service;
    @Autowired
    private PartnerCommissionRuleRepository rules;

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private PartnerCommissionRuleView createRule(String name) {
        return service.create(new CreatePartnerCommissionRuleCommand(name, null, new BigDecimal("10.00"),
                new BigDecimal("10.00"), null));
    }

    private long defaultRuleCount() {
        return rules.findAll().stream().filter(PartnerCommissionRule::isDefaultRule).count();
    }

    @Test
    void makeDefault_movesTheDefaultFromOneRuleToAnother_leavingExactlyOneDefault() {
        PartnerCommissionRuleView first = createRule("IT default A " + unique());
        PartnerCommissionRuleView second = createRule("IT default B " + unique());

        service.makeDefault(first.id());
        assertThat(rules.findById(first.id()).orElseThrow().isDefaultRule()).isTrue();

        service.makeDefault(second.id());
        assertThat(rules.findById(first.id()).orElseThrow().isDefaultRule()).isFalse();
        assertThat(rules.findById(second.id()).orElseThrow().isDefaultRule()).isTrue();
        assertThat(defaultRuleCount()).isEqualTo(1);
    }

    @Test
    void database_rejectsASecondDefaultRule_evenWhenTheServiceIsBypassed() {
        PartnerCommissionRuleView current = createRule("IT one default A " + unique());
        service.makeDefault(current.id());
        PartnerCommissionRule other = rules.findById(createRule("IT one default B " + unique()).id()).orElseThrow();

        other.markAsDefault();

        assertThatThrownBy(() -> rules.saveAndFlush(other)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(defaultRuleCount()).isEqualTo(1);
    }

    @Test
    void database_rejectsDeactivatingTheDefaultRule_evenWhenTheServiceIsBypassed() {
        PartnerCommissionRuleView created = createRule("IT default active " + unique());
        service.makeDefault(created.id());
        PartnerCommissionRule defaultRule = rules.findById(created.id()).orElseThrow();

        defaultRule.deactivate();

        assertThatThrownBy(() -> rules.saveAndFlush(defaultRule)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void database_rejectsSharesAddingUpToMoreThan100_evenWhenTheServiceIsBypassed() {
        PartnerCommissionRule tooGenerous = new PartnerCommissionRule("IT too generous " + unique(), null,
                new BigDecimal("60.00"), new BigDecimal("50.00"), null);

        assertThatThrownBy(() -> rules.saveAndFlush(tooGenerous)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void ruleNames_areUniqueIgnoringCase_inTheServiceAndInTheDatabase() {
        String name = "IT case name " + unique();
        createRule(name);

        assertThatThrownBy(() -> createRule(name.toUpperCase())).isInstanceOf(ConflictException.class);

        PartnerCommissionRule sameNameDifferentCase = new PartnerCommissionRule(name.toUpperCase(), null,
                new BigDecimal("5.00"), new BigDecimal("5.00"), null);
        assertThatThrownBy(() -> rules.saveAndFlush(sameNameDifferentCase))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /**
     * Two Super Admins press "make default" on two different rules at the same moment. Whatever order the
     * database ends up running them in, there must be exactly one default afterwards, and a request that
     * loses the race must fail with an exception the API turns into a clean 409 - never a second default.
     */
    @Test
    void makeDefault_calledConcurrentlyForTwoRules_alwaysLeavesExactlyOneDefault() throws Exception {
        UUID first = createRule("IT race A " + unique()).id();
        UUID second = createRule("IT race B " + unique()).id();
        CountDownLatch startTogether = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Both threads wait on the latch, so they hit the database as close to simultaneously as possible.
            Future<PartnerCommissionRuleView> a = pool.submit(racer(startTogether, first));
            Future<PartnerCommissionRuleView> b = pool.submit(racer(startTogether, second));
            startTogether.countDown();

            int succeeded = 0;
            for (Future<PartnerCommissionRuleView> outcome : List.of(a, b)) {
                try {
                    outcome.get(30, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException e) {
                    // Both exception types are mapped to 409 CONFLICT by GlobalExceptionHandler.
                    assertThat(e.getCause()).isInstanceOfAny(ObjectOptimisticLockingFailureException.class,
                            DataIntegrityViolationException.class);
                }
            }
            assertThat(succeeded).isBetween(1, 2);
        } finally {
            pool.shutdownNow();
        }

        assertThat(defaultRuleCount()).isEqualTo(1);
        UUID winner = rules.findByDefaultRuleTrue().orElseThrow().getId();
        assertThat(winner).isIn(first, second);
    }

    private Callable<PartnerCommissionRuleView> racer(CountDownLatch startTogether, UUID ruleId) {
        return () -> {
            startTogether.await();
            return service.makeDefault(ruleId);
        };
    }
}
