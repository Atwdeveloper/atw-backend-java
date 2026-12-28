package in.anytimework.atwbackend.payroll.credit.domain;

import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rules a late notice's {@link PayrollLateNoticeArrears} row keeps by itself (payroll redesign step 2a-3; plan §18
 * AT-10): it starts PENDING, a pass with a failed day leaves it PENDING ({@code markRun}), and it is finished once,
 * DONE or NOT_AUTOMATIC (with its reason), never to change again. Texts are cut to the columns' 1,000 characters. Pure
 * Java: no Spring context, no database.
 */
class PayrollLateNoticeArrearsTest {

    private static final UUID NOTICE = UUID.fromString("5b0c3f8e-2a51-4d6c-9e7f-1a2b3c4d5e6f");
    private static final Instant FIRST_PASS = Instant.parse("2026-05-20T06:00:00Z");
    private static final Instant NIGHT = Instant.parse("2026-05-20T21:30:00Z");

    /**
     * A row as {@link PayrollLateNoticeArrearsRepository#insertIfAbsent} adds it: the notice's id and PENDING. The
     * entity has no public constructor; JPA creates it.
     */
    private static PayrollLateNoticeArrears pending() {
        PayrollLateNoticeArrears row = BeanUtils.instantiateClass(PayrollLateNoticeArrears.class);
        ReflectionTestUtils.setField(row, "statutoryCategoryVersionId", NOTICE);
        ReflectionTestUtils.setField(row, "status", LateNoticeArrearsStatus.PENDING);
        return row;
    }

    @Test
    void aPendingRow_isNotFinished_andItsIdIsTheNotices() {
        PayrollLateNoticeArrears row = pending();

        assertThat(row.getId()).isEqualTo(NOTICE).isEqualTo(row.getStatutoryCategoryVersionId());
        assertThat(row.isFinished()).isFalse();
    }

    /**
     * A pass with a failed day: the notice stays PENDING for the next night; when it ran and what it did are kept, and
     * no end is set.
     */
    @Test
    void markRun_keepsTheNoticePending_withWhenAndWhatThePassDid() {
        PayrollLateNoticeArrears row = pending();

        row.markRun(FIRST_PASS, "3 day(s) posted (4 credit(s)), 0 line(s) not automatic, 1 failed.");
        row.markRun(NIGHT, "1 day(s) posted (1 credit(s)), 0 line(s) not automatic, 1 failed.");

        assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.PENDING);
        assertThat(row.isFinished()).isFalse();
        assertThat(row.getLastRunAt()).isEqualTo(NIGHT);
        assertThat(row.getLastSummary()).isEqualTo("1 day(s) posted (1 credit(s)), 0 line(s) not automatic, 1 failed.");
        assertThat(row.getCompletedAt()).isNull();
        assertThat(row.getNotAutomaticReason()).isNull();
    }

    @Test
    void markDone_finishesTheNotice_atTheGivenMoment() {
        PayrollLateNoticeArrears row = pending();

        row.markDone(NIGHT, "12 day(s) posted (14 credit(s)), 1 line(s) not automatic, 0 failed.");

        assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.DONE);
        assertThat(row.isFinished()).isTrue();
        assertThat(row.getLastRunAt()).isEqualTo(NIGHT);
        assertThat(row.getCompletedAt()).isEqualTo(NIGHT);
        assertThat(row.getLastSummary())
                .isEqualTo("12 day(s) posted (14 credit(s)), 1 line(s) not automatic, 0 failed.");
        assertThat(row.getNotAutomaticReason()).isNull();
    }

    /** NOT_AUTOMATIC keeps its reason (surrounding spaces removed), which is also the last pass's summary. */
    @Test
    void markNotAutomatic_finishesTheNotice_withItsReason() {
        PayrollLateNoticeArrears row = pending();

        row.markNotAutomatic(FIRST_PASS, "  Not only a rate change: the wage ceiling of Employee PF changed ");

        assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.NOT_AUTOMATIC);
        assertThat(row.isFinished()).isTrue();
        assertThat(row.getNotAutomaticReason())
                .isEqualTo("Not only a rate change: the wage ceiling of Employee PF changed");
        assertThat(row.getLastSummary()).isEqualTo(row.getNotAutomaticReason());
        assertThat(row.getLastRunAt()).isEqualTo(FIRST_PASS);
        assertThat(row.getCompletedAt()).isEqualTo(FIRST_PASS);
    }

    /** NOT_AUTOMATIC needs its reason (a CHECK holds the same), and every transition needs its moment. */
    @Test
    void theTransitions_needTheirMoment_andNotAutomaticItsReason() {
        for (String blank : new String[] {null, "", "   "}) {
            PayrollLateNoticeArrears row = pending();
            assertThatThrownBy(() -> row.markNotAutomatic(FIRST_PASS, blank))
                    .as("reason %s", blank)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("A late notice that gets no automatic arrears needs its reason");
            assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.PENDING);
        }
        PayrollLateNoticeArrears row = pending();
        assertThatThrownBy(() -> row.markRun(null, "x")).isInstanceOf(NullPointerException.class).hasMessage("at");
        assertThatThrownBy(() -> row.markDone(null, "x")).isInstanceOf(NullPointerException.class).hasMessage("at");
        assertThatThrownBy(() -> row.markNotAutomatic(null, "x"))
                .isInstanceOf(NullPointerException.class).hasMessage("at");
        assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.PENDING);
    }

    /**
     * DONE and NOT_AUTOMATIC are final (plan §18 AT-10): no transition is allowed after either, and the row keeps what
     * it was finished with.
     */
    @Test
    void aFinishedNotice_isNeverMovedAgain() {
        PayrollLateNoticeArrears done = pending();
        done.markDone(FIRST_PASS, "Only names or report fields changed: no credit already made changes.");
        PayrollLateNoticeArrears notAutomatic = pending();
        notAutomatic.markNotAutomatic(FIRST_PASS, "Not only a rate change: the 50% rule changed");

        for (PayrollLateNoticeArrears row : new PayrollLateNoticeArrears[] {done, notAutomatic}) {
            String finished = "Payroll already finished with the late notice " + NOTICE + " (" + row.getStatus()
                    + "); it is never run again.";
            assertThatThrownBy(() -> row.markRun(NIGHT, "again"))
                    .isInstanceOf(IllegalStateException.class).hasMessage(finished);
            assertThatThrownBy(() -> row.markDone(NIGHT, "again"))
                    .isInstanceOf(IllegalStateException.class).hasMessage(finished);
            assertThatThrownBy(() -> row.markNotAutomatic(NIGHT, "again"))
                    .isInstanceOf(IllegalStateException.class).hasMessage(finished);
            assertThat(row.getLastRunAt()).isEqualTo(FIRST_PASS);
            assertThat(row.getCompletedAt()).isEqualTo(FIRST_PASS);
        }
        assertThat(done.getStatus()).isEqualTo(LateNoticeArrearsStatus.DONE);
        assertThat(notAutomatic.getStatus()).isEqualTo(LateNoticeArrearsStatus.NOT_AUTOMATIC);
    }

    /**
     * A text longer than the column's 1,000 characters is cut to 1,000, the last one "…"; one that fits is kept whole.
     */
    @Test
    void fitText_cutsToTheColumn_andKeepsWhatFits() {
        String fits = "x".repeat(PayrollLateNoticeArrears.TEXT_MAX_LENGTH);
        String tooLong = "y".repeat(PayrollLateNoticeArrears.TEXT_MAX_LENGTH + 1);

        assertThat(PayrollLateNoticeArrears.TEXT_MAX_LENGTH).isEqualTo(1000);
        assertThat(PayrollLateNoticeArrears.fitText(null)).isNull();
        assertThat(PayrollLateNoticeArrears.fitText(fits)).isEqualTo(fits);
        assertThat(PayrollLateNoticeArrears.fitText(tooLong)).hasSize(1000).endsWith("y…")
                .isEqualTo("y".repeat(999) + "…");
    }

    /** The summaries and the reason go through the same cut. */
    @Test
    void theTransitions_cutTheirTexts() {
        String tooLong = "z".repeat(1200);
        PayrollLateNoticeArrears run = pending();
        PayrollLateNoticeArrears done = pending();
        PayrollLateNoticeArrears notAutomatic = pending();

        run.markRun(FIRST_PASS, tooLong);
        done.markDone(FIRST_PASS, tooLong);
        notAutomatic.markNotAutomatic(FIRST_PASS, tooLong);

        String cut = "z".repeat(999) + "…";
        assertThat(run.getLastSummary()).isEqualTo(cut);
        assertThat(done.getLastSummary()).isEqualTo(cut);
        assertThat(notAutomatic.getNotAutomaticReason()).isEqualTo(cut);
        assertThat(notAutomatic.getLastSummary()).isEqualTo(cut);
    }
}
