package in.anytimework.atwbackend.vacancy.application;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for {@link VacancyCancellationService}'s small helpers (the flow is in VacancyCancellationIntegrationTest). */
class VacancyCancellationServiceTest {

    /** A cancel's status history names who asked, cut to the column's 500 characters (requestedBy may be 500). */
    @Test
    void theHistoryReason_fitsTheColumn_evenForThe500CharacterRequestedBy() {
        assertThat(VacancyCancellationService.historyReason("  Ravi, HR  "))
                .isEqualTo("Cancelled for the company: Ravi, HR");
        assertThat(VacancyCancellationService.historyReason("x".repeat(500)))
                .hasSize(VacancyCancellationService.HISTORY_REASON_MAX)
                .startsWith("Cancelled for the company: xxx")
                .endsWith("…");
    }
}
