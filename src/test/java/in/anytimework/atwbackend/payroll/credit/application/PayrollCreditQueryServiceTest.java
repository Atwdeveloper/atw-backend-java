package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader.ComponentName;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader.RateDetail;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring, no DB) for {@link PayrollCreditQueryService}: the credit detail (versions, named earning
 * lines, statutory lines with their rate rows, deductions, snapshot) and the list's filters (trial included) and sort
 * whitelist. The list's filters are checked by running the {@link Specification} the service built against mocked
 * criteria objects and looking at which conditions it asked for. A credit has a work date ({@code creditDate}) and the
 * month it is paid in ({@code payrollMonth}, plan §18 AJ-17, AL-9); the list filters and sorts by either.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class PayrollCreditQueryServiceTest {

    private static final Instant RELEASED_AT = Instant.parse("2026-11-05T18:30:00Z");

    private final PayrollCreditRepository credits = mock(PayrollCreditRepository.class);
    private final PayrollCreditEarningRepository earnings = mock(PayrollCreditEarningRepository.class);
    private final PayrollCreditStatutoryRepository statutoryLines = mock(PayrollCreditStatutoryRepository.class);
    private final PayComponentNameReader componentNames = mock(PayComponentNameReader.class);
    private final StatutoryRateReader statutoryRates = mock(StatutoryRateReader.class);
    private final DeductionBreakdownResolver deductionBreakdown = mock(DeductionBreakdownResolver.class);
    private final PayrollCorrectionRepository corrections = mock(PayrollCorrectionRepository.class);
    private final AdminActorLookupService adminActors = mock(AdminActorLookupService.class);

    private final UUID versionId = UUID.randomUUID();
    private final UUID vacancyPayStructureId = UUID.randomUUID();
    private final UUID minimumWageRateId = UUID.randomUUID();
    private final UUID basic = UUID.randomUUID();
    private final UUID hra = UUID.randomUUID();
    private final UUID bonus = UUID.randomUUID();

    private PayrollCreditQueryService service() {
        return new PayrollCreditQueryService(credits, earnings, statutoryLines, componentNames, statutoryRates,
                deductionBreakdown, new JsonMapper(), corrections, adminActors);
    }

    /** An unpaid-trial SALARY_DAY credit (HELD), topped up to the minimum wage. Net = 1000 - 120 - 80 - 50 = 750. */
    private PayrollCredit credit(String snapshot) {
        return credit(snapshot, YearMonth.of(2026, 10));
    }

    /**
     * The same credit for 5 Oct 2026, paid in {@code payrollMonth}: a later month when October was fully closed before
     * the credit was made.
     */
    private PayrollCredit credit(String snapshot, YearMonth payrollMonth) {
        return credit(snapshot, payrollMonth, true, false);
    }

    /**
     * The same credit, HELD when {@code held}; otherwise payable: RELEASED with its month when {@code monthReleased},
     * else PENDING (a Salary credit).
     */
    private PayrollCredit credit(String snapshot, YearMonth payrollMonth, boolean held, boolean monthReleased) {
        PayrollCredit credit = new PayrollCredit(new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 10, 5), payrollMonth, CreditType.SALARY_DAY,
                true, vacancyPayStructureId, versionId, minimumWageRateId, snapshot, new BigDecimal("1000"),
                new BigDecimal("120"), new BigDecimal("130"), new BigDecimal("80"), new BigDecimal("50"),
                new BigDecimal("12.5"), true, null, PayStructureType.SALARY, held, monthReleased, false,
                RELEASED_AT));
        ReflectionTestUtils.setField(credit, "id", UUID.randomUUID());
        return credit;
    }

    private static PayrollCreditEarning earning(PayrollCredit credit, UUID componentId, PaySection section,
                                                PayDestination goesTo, boolean extraPayPart, String amount) {
        return PayrollCreditEarning.component(credit.getId(), new PayResult.Line(componentId, "ignored", "ignored",
                section, ComponentKind.ALLOWANCE, new BigDecimal(amount), "", section == PaySection.PAY_RATE_BREAKUP,
                true, goesTo, extraPayPart));
    }

    // =================================================================================================================
    // get
    // =================================================================================================================

    @Test
    void get_unknownId_isNotFound_andReadsNothingElse() {
        UUID id = UUID.randomUUID();
        when(credits.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().get(id)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(earnings, statutoryLines, componentNames, statutoryRates, deductionBreakdown,
                corrections, adminActors);
    }

    @Test
    void get_mapsTheHeaderVersionsLinesDeductionsAndSnapshot() {
        PayrollCredit credit = credit("{\"monthDays\":31,\"settings\":{\"normalHours\":8}}");
        UUID id = credit.getId();
        when(credits.findById(id)).thenReturn(Optional.of(credit));
        when(componentNames.read(List.of(versionId))).thenReturn(new PayComponentNameReader.Names(
                Map.of(versionId, 3), List.of(
                new ComponentName(versionId, 3, basic, "Basic", "Basic Pay", ComponentKind.BASIC_PAY,
                        PaySection.PAY_RATE_BREAKUP, 1),
                new ComponentName(versionId, 3, hra, "House Rent Allowance", " ", ComponentKind.ALLOWANCE,
                        PaySection.PAY_RATE_BREAKUP, 2),
                new ComponentName(versionId, 3, bonus, "Statutory Bonus", "Bonus", ComponentKind.STATUTORY_BONUS,
                        PaySection.BENEFITS, 1))));
        // Saved in no particular order.
        when(earnings.findByPayrollCreditIdIn(List.of(id))).thenReturn(List.of(
                earning(credit, bonus, PaySection.BENEFITS, PayDestination.WALLET, true, "20"),
                earning(credit, hra, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, false, "250"),
                earning(credit, bonus, PaySection.BENEFITS, PayDestination.FUND, false, "80"),
                earning(credit, basic, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, false, "650")));

        UUID employeePf = UUID.randomUUID();
        UUID employerEpf = UUID.randomUUID();
        UUID employeeEsic = UUID.randomUUID();
        UUID employeePfRate = UUID.randomUUID();
        UUID employerEpfRate = UUID.randomUUID();
        UUID employeeEsicRate = UUID.randomUUID();
        when(statutoryLines.findByPayrollCreditIdIn(List.of(id))).thenReturn(List.of(
                new PayrollCreditStatutory(id, employeeEsic, employeeEsicRate, PaidBy.WORKER, new BigDecimal("920"),
                        new BigDecimal("6.9"), null),
                new PayrollCreditStatutory(id, employerEpf, employerEpfRate, PaidBy.COMPANY, new BigDecimal("900"),
                        new BigDecimal("33.03"), null),
                new PayrollCreditStatutory(id, employeePf, employeePfRate, PaidBy.WORKER, new BigDecimal("900"),
                        new BigDecimal("108"), "capped: ₹1,692.00 already this month (all companies)")));
        UUID epf = UUID.randomUUID();
        UUID esic = UUID.randomUUID();
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of(
                employeePfRate, new RateDetail(employeePfRate, employeePf, epf, "EPF", "EPF", "Employee PF",
                        PaidBy.WORKER, "ECR: employee share", new BigDecimal("12.0000"), new BigDecimal("15000.00"),
                        StatutoryRounding.NONE),
                employerEpfRate, new RateDetail(employerEpfRate, employerEpf, epf, "EPF", "EPF", "Employer EPF",
                        PaidBy.COMPANY, "ECR: employer EPF", new BigDecimal("3.6700"), null, StatutoryRounding.NONE),
                employeeEsicRate, new RateDetail(employeeEsicRate, employeeEsic, esic, "ESIC", "ESIC",
                        "Employee ESIC", PaidBy.WORKER, "ESIC file: IP share", new BigDecimal("0.7500"), null,
                        StatutoryRounding.NONE)));
        DeductionAmount canteen = new DeductionAmount(UUID.randomUUID(), UUID.randomUUID(), "Food",
                new BigDecimal("50"), true, "Daily canteen charge");
        when(deductionBreakdown.resolveForCredit(id)).thenReturn(List.of(canteen));

        PayrollCreditDetailView detail = service().get(id);

        PayrollCreditView header = detail.credit();
        assertThat(header.id()).isEqualTo(id);
        assertThat(header.creditDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(header.payrollMonth()).isEqualTo(YearMonth.of(2026, 10));
        assertThat(header.creditType()).isEqualTo(CreditType.SALARY_DAY);
        assertThat(header.vacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(header.trial()).isTrue();
        assertThat(header.status()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(header.releaseKind()).isNull();
        assertThat(header.releasedAt()).isNull();
        assertThat(header.grossAmount()).isEqualByComparingTo("1000");
        assertThat(header.workerStatutoryTotal()).isEqualByComparingTo("120");
        assertThat(header.companyStatutoryTotal()).isEqualByComparingTo("130");
        assertThat(header.fundTotal()).isEqualByComparingTo("80");
        assertThat(header.totalDeductionsApplied()).isEqualByComparingTo("50");
        assertThat(header.netAmount()).isEqualByComparingTo("750");
        assertThat(header.minWageTopUp()).isEqualByComparingTo("12.5");
        assertThat(header.belowMinimumWage()).isTrue();

        assertThat(detail.versions().vacancyPayStructureId()).isEqualTo(vacancyPayStructureId);
        assertThat(detail.versions().payStructureVersionId()).isEqualTo(versionId);
        assertThat(detail.versions().payStructureVersionNo()).isEqualTo(3);
        assertThat(detail.versions().minimumWageRateId()).isEqualTo(minimumWageRateId);

        assertThat(detail.earnings()).extracting(PayrollCreditDetailView.EarningLine::payComponentId)
                .as("by section, then the component's place, the Extra Pay part after the benefit itself")
                .containsExactly(basic, hra, bonus, bonus);
        PayrollCreditDetailView.EarningLine basicLine = detail.earnings().get(0);
        assertThat(basicLine.name()).isEqualTo("Basic");
        assertThat(basicLine.payslipName()).isEqualTo("Basic Pay");
        assertThat(basicLine.kind()).isEqualTo(ComponentKind.BASIC_PAY);
        assertThat(basicLine.section()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
        assertThat(basicLine.lineKind()).isEqualTo(EarningLineKind.COMPONENT);
        assertThat(basicLine.insidePayRate()).isTrue();
        assertThat(basicLine.goesTo()).isEqualTo(PayDestination.WALLET);
        assertThat(basicLine.amount()).isEqualByComparingTo("650");
        assertThat(detail.earnings().get(1).payslipName()).as("a blank payslip name falls back to the name")
                .isEqualTo("House Rent Allowance");
        PayrollCreditDetailView.EarningLine bonusIntoFund = detail.earnings().get(2);
        assertThat(bonusIntoFund.extraPayPart()).isFalse();
        assertThat(bonusIntoFund.goesTo()).isEqualTo(PayDestination.FUND);
        assertThat(bonusIntoFund.kind()).isEqualTo(ComponentKind.STATUTORY_BONUS);
        assertThat(detail.earnings().get(3).extraPayPart()).isTrue();

        assertThat(detail.statutory()).extracting(PayrollCreditDetailView.StatutoryLine::name)
                .as("by category, the worker's own share first")
                .containsExactly("Employee PF", "Employer EPF", "Employee ESIC");
        PayrollCreditDetailView.StatutoryLine pf = detail.statutory().get(0);
        assertThat(pf.statutoryComponentId()).isEqualTo(employeePf);
        assertThat(pf.statutoryComponentRateId()).isEqualTo(employeePfRate);
        assertThat(pf.categoryCode()).isEqualTo("EPF");
        assertThat(pf.paidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(pf.reportField()).isEqualTo("ECR: employee share");
        assertThat(pf.ratePercent()).isEqualByComparingTo("12");
        assertThat(pf.baseAmount()).isEqualByComparingTo("900");
        assertThat(pf.amount()).isEqualByComparingTo("108");
        assertThat(pf.note()).startsWith("capped:");

        assertThat(detail.deductions()).containsExactly(canteen);
        assertThat(detail.snapshot().isObject()).isTrue();
        assertThat(detail.snapshot().get("monthDays").asInt()).isEqualTo(31);
        assertThat(detail.snapshot().get("settings").get("normalHours").asInt()).isEqualTo(8);
    }

    /**
     * Plan §18 AJ-17: a credit made after its work month's full close keeps its work date and shows the later month it
     * is paid in.
     */
    @Test
    void get_aCreditPaidInALaterMonth_showsItsWorkDateAndItsPayrollMonth() {
        PayrollCredit credit = credit("{}", YearMonth.of(2026, 11));
        when(credits.findById(credit.getId())).thenReturn(Optional.of(credit));
        when(componentNames.read(List.of(versionId))).thenReturn(PayComponentNameReader.Names.NONE);

        PayrollCreditView header = service().get(credit.getId()).credit();

        assertThat(header.creditDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(header.payrollMonth()).isEqualTo(YearMonth.of(2026, 11));
    }

    /** Step 1i: the money state's fields come through; a PENDING credit has no release yet. */
    @Test
    void get_showsTheMoneyState_releasedWithItsMonth_orPending() {
        PayrollCredit released = credit("{}", YearMonth.of(2026, 10), false, true);
        PayrollCredit pending = credit("{}", YearMonth.of(2026, 10), false, false);
        when(credits.findById(released.getId())).thenReturn(Optional.of(released));
        when(credits.findById(pending.getId())).thenReturn(Optional.of(pending));
        when(componentNames.read(List.of(versionId))).thenReturn(PayComponentNameReader.Names.NONE);

        PayrollCreditView releasedHeader = service().get(released.getId()).credit();
        PayrollCreditView pendingHeader = service().get(pending.getId()).credit();

        assertThat(releasedHeader.status()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(releasedHeader.releaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
        assertThat(releasedHeader.releasedAt()).isEqualTo(RELEASED_AT);
        assertThat(releasedHeader.vacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(pendingHeader.status()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(pendingHeader.releaseKind()).isNull();
        assertThat(pendingHeader.releasedAt()).isNull();
    }

    @Test
    void get_aCreditWithoutLines_hasEmptyLists() {
        PayrollCredit credit = credit("{}");
        when(credits.findById(credit.getId())).thenReturn(Optional.of(credit));
        when(componentNames.read(List.of(versionId))).thenReturn(PayComponentNameReader.Names.NONE);

        PayrollCreditDetailView detail = service().get(credit.getId());

        assertThat(detail.earnings()).isEmpty();
        assertThat(detail.statutory()).isEmpty();
        assertThat(detail.deductions()).isEmpty();
        assertThat(detail.versions().payStructureVersionNo()).as("the version wasn't found").isNull();
    }

    // =================================================================================================================
    // list
    // =================================================================================================================

    private final Root root = mock(Root.class);
    private final CriteriaQuery query = mock(CriteriaQuery.class);
    private final CriteriaBuilder cb = mock(CriteriaBuilder.class);
    private final Map<String, Path> paths = new HashMap<>();

    /** Runs the list and returns the {@link Specification} it handed to the repository (null for "no filter"). */
    private Specification<PayrollCredit> listAndCaptureSpec(PayrollCreditSearchCriteria criteria, Pageable pageable) {
        when(credits.findAll(nullable(Specification.class), eq(pageable))).thenReturn(new PageImpl<>(List.of()));
        service().list(criteria, pageable);
        ArgumentCaptor<Specification> captor = ArgumentCaptor.forClass(Specification.class);
        verify(credits).findAll(captor.capture(), eq(pageable));
        return captor.getValue();
    }

    /** Evaluates a specification against mocked criteria objects: each attribute name gets its own path. */
    private void evaluate(Specification<PayrollCredit> spec) {
        when(root.get(anyString())).thenAnswer(inv -> paths.computeIfAbsent(inv.getArgument(0),
                name -> mock(Path.class)));
        spec.toPredicate(root, query, cb);
    }

    private static PayrollCreditSearchCriteria noFilters() {
        return new PayrollCreditSearchCriteria(null, null, null, null, null, null, null, null, null);
    }

    @Test
    void list_withoutFilters_passesNoSpecification_andMapsThePage() {
        PayrollCredit credit = credit("{}");
        Pageable pageable = PageRequest.of(0, 20);
        when(credits.findAll(nullable(Specification.class), eq(pageable))).thenReturn(new PageImpl<>(List.of(credit)));

        PageResponse<PayrollCreditView> page = service().list(noFilters(), pageable);

        ArgumentCaptor<Specification> captor = ArgumentCaptor.forClass(Specification.class);
        verify(credits).findAll(captor.capture(), eq(pageable));
        assertThat(captor.getValue()).isNull();
        assertThat(page.content()).singleElement().satisfies(view -> {
            assertThat(view.id()).isEqualTo(credit.getId());
            assertThat(view.creditDate()).isEqualTo(LocalDate.of(2026, 10, 5));
            assertThat(view.payrollMonth()).isEqualTo(YearMonth.of(2026, 10));
            assertThat(view.trial()).isTrue();
            assertThat(view.fundTotal()).isEqualByComparingTo("80");
            assertThat(view.netAmount()).isEqualByComparingTo("750");
        });
    }

    @Test
    void list_appliesEveryFilter_includingTrial() {
        UUID companyId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        UUID vacancyApplicationId = UUID.randomUUID();
        Set<CreditType> types = Set.of(CreditType.SALARY_DAY, CreditType.WEEK_OFF_WORK);
        Set<PayrollCreditStatus> statuses = Set.of(PayrollCreditStatus.HELD);
        LocalDate from = LocalDate.of(2026, 10, 1);
        LocalDate to = LocalDate.of(2026, 10, 31);

        Specification<PayrollCredit> spec = listAndCaptureSpec(new PayrollCreditSearchCriteria(companyId, workerId,
                vacancyApplicationId, types, statuses, false, from, to, YearMonth.of(2026, 11)), PageRequest.of(0, 20));
        evaluate(spec);

        verify(cb).equal(paths.get("companyId"), companyId);
        verify(cb).equal(paths.get("workerId"), workerId);
        verify(cb).equal(paths.get("vacancyApplicationId"), vacancyApplicationId);
        verify(paths.get("creditType")).in(types);
        verify(paths.get("status")).in(statuses);
        verify(cb).equal(paths.get("trial"), (Object) Boolean.FALSE);
        verify(cb).between(paths.get("creditDate"), from, to);
        verify(cb).equal(paths.get("payrollMonth"), (Object) LocalDate.of(2026, 11, 1));
    }

    /** Plan §18 AJ-17: the credits paid in a month, whatever their work date; stored as the month's 1st. */
    @Test
    void list_payrollMonthAlone_filtersTheMonthTheCreditsArePaidIn() {
        Specification<PayrollCredit> spec = listAndCaptureSpec(new PayrollCreditSearchCriteria(null, null, null, null,
                null, null, null, null, YearMonth.of(2026, 12)), PageRequest.of(0, 20));
        evaluate(spec);

        verify(cb).equal(paths.get("payrollMonth"), (Object) LocalDate.of(2026, 12, 1));
        assertThat(paths).as("not the work date").containsOnlyKeys("payrollMonth");
    }

    @Test
    void list_trialTrue_filtersTrialCreditsOnly() {
        Specification<PayrollCredit> spec = listAndCaptureSpec(new PayrollCreditSearchCriteria(null, null, null, null,
                null, true, null, null, null), PageRequest.of(0, 20));
        evaluate(spec);

        verify(cb).equal(paths.get("trial"), (Object) Boolean.TRUE);
        assertThat(paths).containsOnlyKeys("trial");
    }

    @Test
    void list_aSingleDateBound_filtersOnThatSideOnly() {
        LocalDate from = LocalDate.of(2026, 10, 1);
        Specification<PayrollCredit> fromOnly = listAndCaptureSpec(new PayrollCreditSearchCriteria(null, null, null,
                null, null, null, from, null, null), PageRequest.of(0, 20));
        evaluate(fromOnly);

        verify(cb).greaterThanOrEqualTo(paths.get("creditDate"), from);
        verify(cb, never()).lessThanOrEqualTo(any(), any(LocalDate.class));
        verify(cb, never()).between(any(), any(LocalDate.class), any(LocalDate.class));
    }

    @Test
    void list_anUpperDateBoundOnly_filtersOnOrBefore() {
        LocalDate to = LocalDate.of(2026, 10, 31);
        Specification<PayrollCredit> toOnly = listAndCaptureSpec(new PayrollCreditSearchCriteria(null, null, null,
                null, null, null, null, to, null), PageRequest.of(0, 20));
        evaluate(toOnly);

        verify(cb).lessThanOrEqualTo(paths.get("creditDate"), to);
        verify(cb, never()).greaterThanOrEqualTo(any(), any(LocalDate.class));
    }

    @Test
    void list_emptyTypeAndStatusSets_areNoFilter() {
        Specification<PayrollCredit> spec = listAndCaptureSpec(new PayrollCreditSearchCriteria(null, null, null,
                Set.of(), Set.of(), null, null, null, null), PageRequest.of(0, 20));

        assertThat(spec).isNull();
    }

    @Test
    void list_sortedByAnAllowedColumn_isAccepted() {
        for (String column : PayrollCreditQueryService.ALLOWED_SORT) {
            Pageable pageable = PageRequest.of(0, 20, Sort.by(column));
            when(credits.findAll(nullable(Specification.class), eq(pageable))).thenReturn(new PageImpl<>(List.of()));

            assertThat(service().list(noFilters(), pageable).content()).isEmpty();
        }
        assertThat(PayrollCreditQueryService.ALLOWED_SORT)
                .containsExactlyInAnyOrder("netAmount", "creditDate", "payrollMonth", "creditType", "status",
                        "createdAt");
    }

    @Test
    void list_sortedByAColumnNotAllowed_isRejected_beforeAnyQuery() {
        Pageable pageable = PageRequest.of(0, 20, Sort.by("grossAmount"));

        assertThatThrownBy(() -> service().list(noFilters(), pageable)).isInstanceOf(ValidationException.class);
        verifyNoInteractions(credits);
    }
}
