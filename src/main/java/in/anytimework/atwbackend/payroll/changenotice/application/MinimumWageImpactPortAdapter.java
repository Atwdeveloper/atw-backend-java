package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpact;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpactPort;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpactRequest;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * Payroll's side of masterdata's {@link MinimumWageImpactPort} (payroll redesign step 2d): the impact block of the
 * minimum wage preview, worked out by {@link ChangeImpactService#minimumWagePreview} and handed back in masterdata's
 * own type. See the port's Javadoc for why masterdata declares the interface and payroll implements it.
 *
 * <p>Only the shape changes here: every count, amount, text and {@code null} is passed on as it is, and the money
 * block becomes {@link MinimumWageImpact#money()}. The statutory money block is dropped: a minimum wage change never
 * has one, and masterdata's type has no place for it.</p>
 */
@Component
class MinimumWageImpactPortAdapter implements MinimumWageImpactPort {

    private final ChangeImpactService impacts;

    MinimumWageImpactPortAdapter(ChangeImpactService impacts) {
        this.impacts = impacts;
    }

    @Override
    public MinimumWageImpact impact(MinimumWageImpactRequest request) {
        Objects.requireNonNull(request, "request");
        return toImpact(impacts.minimumWagePreview(request.stateId(), request.skillCategoryId(),
                request.effectiveFrom(), request.lateNotice(), request.rateBefore(), request.rateAfter()));
    }

    /** {@code view} in masterdata's type: the same figures and texts, with the minimum wage money as {@code money}. */
    static MinimumWageImpact toImpact(ChangeImpactView view) {
        Objects.requireNonNull(view, "view");
        List<MinimumWageImpact.CompanyCount> topCompanies = view.topCompanies() == null ? List.of()
                : view.topCompanies().stream()
                        .map(c -> new MinimumWageImpact.CompanyCount(c.companyId(), c.companyName(), c.vacancies(),
                                c.workers()))
                        .toList();
        ChangeImpactView.MinimumWageMoney m = view.minimumWageMoney();
        MinimumWageImpact.Money money = m == null ? null
                : new MinimumWageImpact.Money(m.vacanciesBelow(), m.workersBelow(), m.companyBillChangePerDay(),
                        m.workerWagesChangePerDay(), m.vacanciesQuoted(), m.vacanciesNotQuoted(), m.notes());
        ChangeImpactView.AlreadyCredited a = view.alreadyCredited();
        MinimumWageImpact.AlreadyCredited alreadyCredited = a == null ? null
                : new MinimumWageImpact.AlreadyCredited(a.from(), a.to(), a.credits(), a.workers(), a.companies(),
                        a.text());
        return new MinimumWageImpact(view.countedOn(), view.scope(), view.vacancies(), view.workers(),
                view.companies(), view.companiesNotified(), topCompanies, money, alreadyCredited, view.notes());
    }
}
