package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategory;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersion;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersionRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRate;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRateRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link StatutoryRateReader}: what the credit writer and the reports read about the statutory rate rows a credit's
 * lines point at. {@code ceilingComponentIds} tells a trial release which saved lines belong in the worker's running
 * totals (only rows with a monthly wage ceiling, e.g. Employee PF); {@code details} gives each rate row's category code
 * and name for the payslip and the PF/ESIC files. The three repositories are Mockito mocks returning real entities.
 */
class StatutoryRateReaderTest {

    private static final UUID EPF_CATEGORY = id("category EPF");
    private static final UUID ESIC_CATEGORY = id("category ESIC");
    private static final UUID EPF_VERSION = id("version EPF");
    private static final UUID ESIC_VERSION = id("version ESIC");
    private static final UUID EMPLOYEE_PF = id("component Employee PF");
    private static final UUID EMPLOYER_EPF = id("component Employer EPF");
    private static final UUID EMPLOYEE_ESIC = id("component Employee ESIC");

    private final StatutoryComponentRateRepository rates = mock(StatutoryComponentRateRepository.class);
    private final StatutoryCategoryVersionRepository versions = mock(StatutoryCategoryVersionRepository.class);
    private final StatutoryCategoryRepository categories = mock(StatutoryCategoryRepository.class);
    private final StatutoryRateReader reader = new StatutoryRateReader(rates, versions, categories);

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("statutory-rate-reader-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** A saved rate row (its id is set as the database would). */
    private static StatutoryComponentRate rate(String rateName, UUID versionId, UUID componentId, String name,
                                               PaidBy paidBy, String reportField, String ratePercent,
                                               String wageCeiling) {
        StatutoryComponentRate rate = new StatutoryComponentRate(versionId, componentId, name, paidBy, reportField, true,
                new BigDecimal(ratePercent), wageCeiling == null ? null : new BigDecimal(wageCeiling), null, null,
                StatutoryRounding.UP);
        ReflectionTestUtils.setField(rate, "id", id(rateName));
        return rate;
    }

    private static StatutoryCategoryVersion version(UUID versionId, UUID categoryId, EligibilityRule rule,
                                                    EligibilityPeriod period) {
        StatutoryCategoryVersion version = new StatutoryCategoryVersion(categoryId, LocalDate.of(2026, 4, 1), true,
                rule, rule == EligibilityRule.WAGE_LIMIT ? new BigDecimal("21000") : null, period, true, false,
                "Seeded");
        ReflectionTestUtils.setField(version, "id", versionId);
        return version;
    }

    private static StatutoryCategory category(UUID categoryId, String code, String name, int order) {
        StatutoryCategory category = new StatutoryCategory(code, name, order);
        ReflectionTestUtils.setField(category, "id", categoryId);
        return category;
    }

    private static StatutoryComponentRate employeePf() {
        return rate("rate Employee PF", EPF_VERSION, EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, "EPF_EE", "12.0000",
                "15000.00");
    }

    private static StatutoryComponentRate employerEpf() {
        return rate("rate Employer EPF", EPF_VERSION, EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, "EPF_ER",
                "3.6700", null);
    }

    private static StatutoryComponentRate employeeEsic() {
        return rate("rate Employee ESIC", ESIC_VERSION, EMPLOYEE_ESIC, "Employee ESIC", PaidBy.WORKER, "ESIC_EE",
                "0.7500", null);
    }

    // ---- ceilingComponentIds ------------------------------------------------------------------------------------

    @Test
    void ceilingComponentIds_keepsOnlyTheRowsWithAMonthlyCeiling() {
        StatutoryComponentRate zeroCeiling = rate("rate Employee PF zero", EPF_VERSION, id("component odd"),
                "Odd row", PaidBy.WORKER, null, "1.0000", "0");
        StatutoryComponentRate pfAgain = rate("rate Employee PF v2", id("version EPF 2"), EMPLOYEE_PF, "Employee PF",
                PaidBy.WORKER, "EPF_EE", "12.0000", "15000.00");
        List<UUID> asked = List.of(id("rate Employee PF"), id("rate Employer EPF"), id("rate Employee ESIC"),
                id("rate Employee PF zero"), id("rate Employee PF v2"));
        when(rates.findAllById(asked)).thenReturn(List.of(employeePf(), employerEpf(), employeeEsic(), zeroCeiling,
                pfAgain));

        // Two rate rows of the same statutory row (two months, two versions) give its component id once.
        assertThat(reader.ceilingComponentIds(asked)).containsExactly(EMPLOYEE_PF);
    }

    @Test
    void ceilingComponentIds_withNoRateIds_readsNothing() {
        assertThat(reader.ceilingComponentIds(List.of())).isEmpty();
        verifyNoInteractions(rates, versions, categories);
    }

    // ---- details ------------------------------------------------------------------------------------------------

    @Test
    void details_givesEachRateRowWithItsCategoryCodeAndName() {
        List<UUID> asked = List.of(id("rate Employee PF"), id("rate Employer EPF"), id("rate Employee ESIC"));
        when(rates.findAllById(asked)).thenReturn(List.of(employeePf(), employerEpf(), employeeEsic()));
        when(versions.findAllById(any())).thenReturn(List.of(
                version(EPF_VERSION, EPF_CATEGORY, EligibilityRule.EVERYONE, EligibilityPeriod.MONTH),
                version(ESIC_VERSION, ESIC_CATEGORY, EligibilityRule.WAGE_LIMIT, EligibilityPeriod.HALF_YEAR)));
        when(categories.findAllById(any())).thenReturn(List.of(
                category(EPF_CATEGORY, "EPF", "Employees' Provident Fund", 1),
                category(ESIC_CATEGORY, "ESIC", "Employees' State Insurance", 2)));

        Map<UUID, StatutoryRateReader.RateDetail> details = reader.details(asked);

        assertThat(details.keySet()).containsExactlyElementsOf(asked);
        StatutoryRateReader.RateDetail pf = details.get(id("rate Employee PF"));
        assertThat(pf.rateId()).isEqualTo(id("rate Employee PF"));
        assertThat(pf.statutoryComponentId()).isEqualTo(EMPLOYEE_PF);
        assertThat(pf.categoryId()).isEqualTo(EPF_CATEGORY);
        assertThat(pf.categoryCode()).isEqualTo("EPF");
        assertThat(pf.categoryName()).isEqualTo("Employees' Provident Fund");
        assertThat(pf.name()).isEqualTo("Employee PF");
        assertThat(pf.paidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(pf.reportField()).isEqualTo("EPF_EE");
        assertThat(pf.ratePercent()).isEqualByComparingTo("12");
        assertThat(pf.wageCeiling()).isEqualByComparingTo("15000");

        StatutoryRateReader.RateDetail employer = details.get(id("rate Employer EPF"));
        assertThat(employer.categoryCode()).isEqualTo("EPF");
        assertThat(employer.paidBy()).isEqualTo(PaidBy.COMPANY);
        assertThat(employer.wageCeiling()).isNull();

        StatutoryRateReader.RateDetail esic = details.get(id("rate Employee ESIC"));
        assertThat(esic.categoryId()).isEqualTo(ESIC_CATEGORY);
        assertThat(esic.categoryCode()).isEqualTo("ESIC");
        assertThat(esic.categoryName()).isEqualTo("Employees' State Insurance");
        assertThat(esic.ratePercent()).isEqualByComparingTo("0.75");
    }

    @Test
    void details_withNoRateIds_readsNothing() {
        assertThat(reader.details(List.of())).isEmpty();
        verifyNoInteractions(rates, versions, categories);
    }
}
