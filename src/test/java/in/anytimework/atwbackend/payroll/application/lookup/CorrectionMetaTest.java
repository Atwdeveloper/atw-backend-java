package in.anytimework.atwbackend.payroll.application.lookup;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

/**
 * {@link CorrectionMeta}, what attendance hands payroll with an approved correction (plan §18 AS-58, AS-61): the
 * approval, the reason and the fingerprint are required, and the change summary is fitted to the header's column
 * (VARCHAR(500)) here, so a long text never fails the posting: surrounding spaces are removed, a blank text becomes
 * {@code null}, and a longer one is cut to 500 characters, the last one "…". Pure Java.
 */
class CorrectionMetaTest {

    private static final UUID APPROVAL = UUID.randomUUID();
    private static final UUID MAKER = UUID.randomUUID();
    private static final UUID CHECKER = UUID.randomUUID();
    private static final String REASON = "The check-out was entered late";
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);

    private static CorrectionMeta meta(String changeSummary) {
        return new CorrectionMeta(APPROVAL, REASON, MAKER, CHECKER, false, FINGERPRINT, changeSummary);
    }

    @Test
    void aChangeSummary_losesItsSurroundingSpaces() {
        assertThat(meta("  Marked absent (was 09:00–18:00)\t").changeSummary())
                .isEqualTo("Marked absent (was 09:00–18:00)");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "    ", " \t\n "})
    void aMissingOrBlankChangeSummary_becomesNull(String changeSummary) {
        assertThat(meta(changeSummary).changeSummary()).isNull();
    }

    @Test
    void aChangeSummaryOf500Characters_isKeptWhole_evenWithSurroundingSpaces() {
        String longest = "a".repeat(500);

        assertThat(meta(longest).changeSummary()).isEqualTo(longest);
        assertThat(meta("   " + longest + "   ").changeSummary()).isEqualTo(longest);
    }

    @Test
    void aLongerChangeSummary_isCutTo500Characters_endingWithAnEllipsis() {
        String cut = meta("b".repeat(499) + "cdef").changeSummary();

        assertThat(cut).hasSize(CorrectionMeta.CHANGE_SUMMARY_MAX_LENGTH).isEqualTo("b".repeat(499) + "…");
    }

    @Test
    void theConstructorWithoutAChangeSummary_givesNone() {
        CorrectionMeta meta = new CorrectionMeta(APPROVAL, REASON, MAKER, MAKER, true, FINGERPRINT);

        assertThat(meta.changeSummary()).isNull();
        assertThat(meta.selfApproved()).isTrue();
        assertThat(meta.approvedByAdminId()).isEqualTo(MAKER);
    }

    @Test
    void theApprovalReasonAndFingerprint_areRequired_andNamedWhenMissing() {
        assertThatNullPointerException()
                .isThrownBy(() -> new CorrectionMeta(null, REASON, MAKER, CHECKER, false, FINGERPRINT, null))
                .withMessage("attendanceApprovalId");
        assertThatNullPointerException()
                .isThrownBy(() -> new CorrectionMeta(APPROVAL, null, MAKER, CHECKER, false, FINGERPRINT, null))
                .withMessage("reason");
        assertThatNullPointerException()
                .isThrownBy(() -> new CorrectionMeta(APPROVAL, REASON, MAKER, CHECKER, false, null, null))
                .withMessage("expectedFingerprint");
    }
}
