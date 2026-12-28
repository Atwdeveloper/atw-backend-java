package in.anytimework.atwbackend.shared.outbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link OutboxMaintenance}'s retry rules without a database (payroll redesign step 1h-4): when a failed event's next
 * try is due, what the retry step asks Spring Modulith for, and the order of the four steps. The SQL steps run against
 * the database in {@link OutboxMaintenanceIntegrationTest}.
 */
class OutboxMaintenanceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T10:15:00Z");
    private static final OutboxProperties DEFAULTS =
            new OutboxProperties(Duration.ofHours(1), 8, Duration.ofDays(7), 100);

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FailedEventPublications failedPublications = mock(FailedEventPublications.class);
    private final OutboxMaintenance maintenance = new OutboxMaintenance(jdbc, failedPublications, DEFAULTS,
            Clock.fixed(NOW, ZoneId.of("Asia/Kolkata")));

    // ==================================================================================================== retry delay

    /** 15 minutes after the first try, doubling with each try, never more than 4 hours. */
    @ParameterizedTest(name = "after try {0}: {1} minutes")
    @CsvSource({"1, 15", "2, 30", "3, 60", "4, 120", "5, 240", "6, 240", "8, 240", "40, 240", "2147483647, 240",
            "0, 15", "-1, 15"})
    void retryDelay_doublesFrom15Minutes_upTo4Hours(int attempts, long minutes) {
        assertThat(OutboxMaintenance.retryDelay(attempts)).isEqualTo(Duration.ofMinutes(minutes));
    }

    /** 8 tries (the default) span about 16 hours: 15 min + 30 min + 1 h + 2 h + 4 h + 4 h + 4 h after the first. */
    @Test
    void eightTries_spanAboutSixteenHours() {
        Duration total = Duration.ZERO;
        for (int attempts = 1; attempts < DEFAULTS.maxAttempts(); attempts++) {
            total = total.plus(OutboxMaintenance.retryDelay(attempts));
        }
        assertThat(total).isEqualTo(Duration.ofMinutes(15 + 30 + 60 + 120 + 240 * 3));
    }

    // ========================================================================================================= is due

    @Test
    void anEventIsDue_theDelayAfterItsLastTry_notASecondBefore() {
        Instant lastTry = NOW.minus(Duration.ofMinutes(30));

        assertThat(OutboxMaintenance.isDue(publication(2, NOW.minus(Duration.ofDays(1)), lastTry), NOW))
                .as("30 minutes after the 2nd try").isTrue();
        assertThat(OutboxMaintenance.isDue(publication(2, NOW.minus(Duration.ofDays(1)), lastTry.plusSeconds(1)), NOW))
                .isFalse();
        assertThat(OutboxMaintenance.isDue(publication(3, NOW.minus(Duration.ofDays(1)), lastTry), NOW))
                .as("the 3rd try waits an hour").isFalse();
    }

    @Test
    void anEventNeverRetried_countsFromItsFirstDelivery() {
        assertThat(OutboxMaintenance.isDue(publication(1, NOW.minus(Duration.ofMinutes(15)), null), NOW)).isTrue();
        assertThat(OutboxMaintenance.isDue(publication(1, NOW.minus(Duration.ofMinutes(14)), null), NOW)).isFalse();
    }

    // ========================================================================================================== retry

    /**
     * The retry step reads a wide window of the oldest failed events (so ones still waiting out their delay can't hide a
     * due one; Spring Modulith's own in-flight limit is lifted, the room is this step's), never one younger than the
     * stuck limit, and lets through the due ones; it counts what its filter let through.
     */
    @Test
    void retry_readsAWideWindow_andResubmitsTheFailedEventsThatAreDue_andCountsThem() {
        EventPublication due = publication(1, NOW.minus(Duration.ofHours(1)), null);
        EventPublication alsoDue = publication(5, NOW.minus(Duration.ofDays(1)), NOW.minus(Duration.ofHours(4)));
        EventPublication notYet = publication(3, NOW.minus(Duration.ofDays(1)), NOW.minus(Duration.ofMinutes(59)));
        resubmitTests(due, notYet, alsoDue);

        assertThat(maintenance.retryDue(NOW)).isEqualTo(2);

        ArgumentCaptor<ResubmissionOptions> options = ArgumentCaptor.forClass(ResubmissionOptions.class);
        verify(failedPublications).resubmit(options.capture());
        assertThat(options.getValue().getBatchSize()).isEqualTo(OutboxMaintenance.READ_WINDOW);
        assertThat(options.getValue().getMaxInFlight()).isEqualTo(Integer.MAX_VALUE);
        assertThat(options.getValue().getMinAge()).isEqualTo(Duration.ofHours(1));
    }

    /**
     * At most a batch is sent per run, less the retries still running: with 98 of 100 running, only the first two due
     * events (in Spring Modulith's order, oldest first) go; the third waits for the next run.
     */
    @Test
    void retry_sendsNoMoreThanTheRoomLeftByTheRetriesStillRunning() {
        when(jdbc.queryForObject(startsWith("SELECT count(*)"), eq(Long.class))).thenReturn(98L);
        EventPublication first = publication(1, NOW.minus(Duration.ofHours(3)), null);
        EventPublication second = publication(1, NOW.minus(Duration.ofHours(2)), null);
        EventPublication third = publication(1, NOW.minus(Duration.ofHours(1)), null);
        List<Boolean> accepted = resubmitTests(first, second, third);

        assertThat(maintenance.retryDue(NOW)).isEqualTo(2);
        assertThat(accepted).containsExactly(true, true, false);
    }

    @Test
    void retry_withAFullBatchStillRunning_sendsNothing_andDoesNotRead() {
        when(jdbc.queryForObject(startsWith("SELECT count(*)"), eq(Long.class))).thenReturn(100L);

        assertThat(maintenance.retryDue(NOW)).isZero();
        verify(failedPublications, never()).resubmit(any());
    }

    /**
     * A due event whose stored JSON no longer reads is not sent (Spring Modulith's send would throw and end the run);
     * once a day has passed since its last try it is given up (its tries set to the maximum), so the next dead-letter
     * step moves it. One tried more recently is only skipped.
     */
    @Test
    void retry_skipsAnEventThatCantBeRead_andGivesItUpADayAfterItsLastTry() {
        EventPublication longUnreadable = publication(2, NOW.minus(Duration.ofDays(3)), NOW.minus(Duration.ofDays(2)));
        UUID longUnreadableId = UUID.randomUUID();
        when(longUnreadable.getIdentifier()).thenReturn(longUnreadableId);
        when(longUnreadable.getEvent()).thenThrow(new IllegalStateException("JSON no longer fits the class"));
        EventPublication recentlyUnreadable = publication(1, NOW.minus(Duration.ofHours(1)), null);
        when(recentlyUnreadable.getEvent()).thenThrow(new IllegalStateException("JSON no longer fits the class"));
        EventPublication fine = publication(1, NOW.minus(Duration.ofHours(1)), null);
        List<Boolean> accepted = resubmitTests(longUnreadable, recentlyUnreadable, fine);

        assertThat(maintenance.retryDue(NOW)).isEqualTo(1);

        assertThat(accepted).containsExactly(false, false, true);
        ArgumentCaptor<List<Object[]>> givenUp = listCaptor();
        verify(jdbc).batchUpdate(startsWith("UPDATE event_publication"), givenUp.capture());
        assertThat(givenUp.getValue()).singleElement().satisfies(args -> assertThat(args).containsExactly(8,
                longUnreadableId));
    }

    // ============================================================================================================ run

    /**
     * One run: stuck events first (so they can be retried in the same run), then dead letters (so they aren't
     * retried), then the retry, then the purge; the summary counts each.
     */
    @Test
    void run_rescuesThenDeadLettersThenRetriesThenPurges_andSumsItUp() {
        when(jdbc.queryForObject(startsWith("SELECT count(*)"), eq(Long.class))).thenReturn(0L);
        when(jdbc.update(startsWith("UPDATE event_publication"), any(Object[].class))).thenReturn(2);
        when(jdbc.queryForList(startsWith("WITH moved"), eq(String.class), any(Object[].class)))
                .thenReturn(List.of("4a3c3f5e-0000-0000-0000-000000000001 attendance.credit-final-day"));
        when(jdbc.update(startsWith("DELETE FROM event_publication"), any(Object[].class))).thenReturn(7);

        String summary = maintenance.run();

        assertThat(summary).isEqualTo("Outbox: 2 stuck marked failed, 1 dead-lettered, 0 retried, 7 finished deleted.");
        InOrder order = inOrder(jdbc, failedPublications);
        order.verify(jdbc).update(startsWith("UPDATE event_publication"), any(Object[].class));
        order.verify(jdbc).queryForList(startsWith("WITH moved"), eq(String.class), any(Object[].class));
        order.verify(failedPublications).resubmit(any(ResubmissionOptions.class));
        order.verify(jdbc).update(startsWith("DELETE FROM event_publication"), any(Object[].class));
    }

    /**
     * A retry step that throws (Spring Modulith failing to read or send) doesn't stop the purge; the run then fails with
     * the summary, so the job's row shows it.
     */
    @Test
    void run_whoseRetryThrows_stillPurges_andThenFails() {
        when(jdbc.queryForObject(startsWith("SELECT count(*)"), eq(Long.class))).thenReturn(0L);
        doThrow(new IllegalStateException("cannot read the table"))
                .when(failedPublications).resubmit(any(ResubmissionOptions.class));
        when(jdbc.update(startsWith("DELETE FROM event_publication"), any(Object[].class))).thenReturn(3);

        assertThatThrownBy(maintenance::run).isInstanceOf(IllegalStateException.class)
                .hasMessage("Outbox: 0 stuck marked failed, 0 dead-lettered, the retry failed, 3 finished deleted. "
                        + "Retry error: cannot read the table");
        verify(jdbc).update(startsWith("DELETE FROM event_publication"), any(Object[].class));
    }

    /**
     * Failed events of a class this version doesn't have (Spring Modulith drops them when it reads, so they'd never be
     * retried) are given up a day after their last try, before the dead-letter step moves them; known classes are not.
     */
    @Test
    void deadLetter_givesUpTheFailedEventsOfAClassThisVersionDoesntHave() {
        when(jdbc.queryForList(startsWith("SELECT DISTINCT event_type"), eq(String.class), any(Object[].class)))
                .thenReturn(List.of("java.lang.String", "in.anytimework.atwbackend.NoSuchEvent"));

        maintenance.deadLetter(NOW);

        ArgumentCaptor<List<Object[]>> givenUp = listCaptor();
        InOrder order = inOrder(jdbc);
        order.verify(jdbc).batchUpdate(startsWith("UPDATE event_publication"), givenUp.capture());
        order.verify(jdbc).queryForList(startsWith("WITH moved"), eq(String.class), any(Object[].class));
        assertThat(givenUp.getValue()).singleElement().satisfies(args -> assertThat(args).containsExactly(8,
                "in.anytimework.atwbackend.NoSuchEvent", Timestamp.from(NOW.minus(Duration.ofDays(1)))));
    }

    // ===================================================================================================== properties

    @Test
    void theSettings_refuseValuesThatWouldBreakTheJob() {
        assertThatThrownBy(() -> new OutboxProperties(Duration.ofHours(1), 1, Duration.ofDays(7), 100))
                .as("one try would dead-letter every failure at once").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxProperties(Duration.ofHours(1), 8, Duration.ofDays(7), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxProperties(Duration.ofHours(1), 8, Duration.ofDays(7), 1001))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxProperties(Duration.ZERO, 8, Duration.ofDays(7), 100))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxProperties(Duration.ofMinutes(14), 8, Duration.ofDays(7), 100))
                .as("a short stuck limit would send every busy event twice").isInstanceOf(IllegalArgumentException.class);
        assertThat(new OutboxProperties(Duration.ofMinutes(15), 8, Duration.ofDays(7), 100).stuckAfter())
                .isEqualTo(Duration.ofMinutes(15));
        assertThatThrownBy(() -> new OutboxProperties(Duration.ofHours(1), 8, null, 100))
                .isInstanceOf(NullPointerException.class);
    }

    // ======================================================================================================= helpers

    /**
     * Spring Modulith's resubmit as far as this step sees it: the filter tested on each event in turn; returns what the
     * filter answered for each.
     */
    private List<Boolean> resubmitTests(EventPublication... publications) {
        List<Boolean> accepted = new ArrayList<>();
        doAnswer(invocation -> {
            ResubmissionOptions options = invocation.getArgument(0);
            for (EventPublication publication : publications) {
                accepted.add(options.getFilter().test(publication));
            }
            return null;
        }).when(failedPublications).resubmit(any(ResubmissionOptions.class));
        return accepted;
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<Object[]>> listCaptor() {
        return ArgumentCaptor.forClass((Class<List<Object[]>>) (Class<?>) List.class);
    }

    private static EventPublication publication(int attempts, Instant publishedAt, Instant lastResubmittedAt) {
        EventPublication publication = mock(EventPublication.class);
        when(publication.getCompletionAttempts()).thenReturn(attempts);
        when(publication.getPublicationDate()).thenReturn(publishedAt);
        when(publication.getLastResubmissionDate()).thenReturn(lastResubmittedAt);
        return publication;
    }
}
