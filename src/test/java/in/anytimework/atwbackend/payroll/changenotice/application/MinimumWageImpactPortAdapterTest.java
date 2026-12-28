package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpact;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpactRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link MinimumWageImpactPortAdapter}: masterdata's request reaches payroll's minimum wage preview
 * as it is, and the preview comes back in masterdata's type with every figure in its own place (the money block as
 * {@code money}), nothing added and every {@code null} kept. Each number is different, so a swapped field shows.
 */
class MinimumWageImpactPortAdapterTest {

    private static final UUID STATE = UUID.randomUUID();
    private static final UUID SKILL_CATEGORY = UUID.randomUUID();
    private static final UUID COMPANY_A = UUID.randomUUID();
    private static final UUID COMPANY_B = UUID.randomUUID();
    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 12, 26);
    private static final BigDecimal BEFORE = new BigDecimal("300.00");
    private static final BigDecimal AFTER = new BigDecimal("350.00");

    private final ChangeImpactService impacts = mock(ChangeImpactService.class);
    private final MinimumWageImpactPortAdapter adapter = new MinimumWageImpactPortAdapter(impacts);

    @Test
    void theRequestReachesThePreviewAsItIs_andEveryFigureComesBackInItsPlace() {
        ChangeImpactView view = new ChangeImpactView(FROM, "Running vacancies of the state and skill category", 3, 11,
                2, true,
                List.of(new ChangeImpactView.CompanyCount(COMPANY_A, "Acme Works", 2, 8),
                        new ChangeImpactView.CompanyCount(COMPANY_B, "Bolt Foods", 1, 3)),
                null,
                new ChangeImpactView.MinimumWageMoney(1, 4, new BigDecimal("812.50"), new BigDecimal("640.25"), 5, 6,
                        List.of("A money note.")),
                new ChangeImpactView.AlreadyCredited(FROM, TO, 12, 9, 7, "12 credits already made."),
                List.of("A count note."));
        when(impacts.minimumWagePreview(STATE, SKILL_CATEGORY, FROM, true, BEFORE, AFTER)).thenReturn(view);

        MinimumWageImpact impact = adapter.impact(new MinimumWageImpactRequest(STATE, SKILL_CATEGORY, FROM, true,
                BEFORE, AFTER));

        assertThat(impact.countedOn()).isEqualTo(FROM);
        assertThat(impact.scope()).isEqualTo("Running vacancies of the state and skill category");
        assertThat(impact.vacancies()).isEqualTo(3);
        assertThat(impact.workers()).isEqualTo(11);
        assertThat(impact.companies()).isEqualTo(2);
        assertThat(impact.companiesNotified()).isTrue();
        assertThat(impact.topCompanies()).containsExactly(
                new MinimumWageImpact.CompanyCount(COMPANY_A, "Acme Works", 2, 8),
                new MinimumWageImpact.CompanyCount(COMPANY_B, "Bolt Foods", 1, 3));
        assertThat(impact.money()).isEqualTo(new MinimumWageImpact.Money(1, 4, new BigDecimal("812.50"),
                new BigDecimal("640.25"), 5, 6, List.of("A money note.")));
        assertThat(impact.alreadyCredited()).isEqualTo(new MinimumWageImpact.AlreadyCredited(FROM, TO, 12, 9, 7,
                "12 credits already made."));
        assertThat(impact.notes()).containsExactly("A count note.");
    }

    @Test
    void noMoneyNothingCreditedAndNoCompanies_comeBackAsSuch() {
        MinimumWageImpact impact = MinimumWageImpactPortAdapter.toImpact(new ChangeImpactView(FROM, "Scope", 0, 0, 0,
                false, List.of(), null, null, null, List.of()));

        assertThat(impact.money()).isNull();
        assertThat(impact.alreadyCredited()).isNull();
        assertThat(impact.topCompanies()).isEmpty();
        assertThat(impact.notes()).isEmpty();
        assertThat(impact.companiesNotified()).isFalse();
    }
}
