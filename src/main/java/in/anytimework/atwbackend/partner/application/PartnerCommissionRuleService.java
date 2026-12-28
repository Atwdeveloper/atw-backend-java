package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The partner commission-rule catalog (spec section 12.7): create a rule, relabel it, choose the single
 * default rule that every new partner is bound to, and retire rules no longer offered.
 *
 * <p>Business rules enforced here (the database repeats the important ones as a backstop - see V81):</p>
 * <ul>
 *   <li>The two shares come out of the same service fee, so together they must not exceed 100%.</li>
 *   <li>Names are unique ignoring case.</li>
 *   <li>Commercial terms never change after creation - only the labels do ({@link #update}).</li>
 *   <li>Exactly one default, and the default must be ACTIVE: an INACTIVE rule cannot be made the default,
 *       and the default cannot be deactivated (make another rule the default first).</li>
 * </ul>
 *
 * <p>INACTIVE means "no longer offered": from the next slice on, an inactive rule can no longer be newly
 * assigned to a partner, while partners already on it keep it. Rules are never deleted - a commission
 * computed with a rule must stay explainable forever.</p>
 *
 * <p>Authorization is enforced at the controller (reads: {@code partner.view}; every write: Super Admin
 * only), matching every other admin-facing service in this codebase.</p>
 */
@Service
public class PartnerCommissionRuleService {

    /** Real, directly queryable scalar columns only - see {@link SortValidation}'s Javadoc for why. */
    private static final Set<String> ALLOWED_SORT =
            Set.of("name", "companySharePercent", "workerSharePercent", "status", "createdAt");

    private static final BigDecimal MAX_TOTAL_SHARE_PERCENT = new BigDecimal("100");

    private final PartnerCommissionRuleRepository rules;

    PartnerCommissionRuleService(PartnerCommissionRuleRepository rules) {
        this.rules = rules;
    }

    @Transactional(readOnly = true)
    public PageResponse<PartnerCommissionRuleView> list(PartnerCommissionRuleSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<PartnerCommissionRule>> predicates = new ArrayList<>();
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(PartnerCommissionRuleSpecifications.hasStatuses(criteria.statuses()));
        }
        if (StringUtils.hasText(criteria.search())) {
            predicates.add(PartnerCommissionRuleSpecifications.nameContains(criteria.search()));
        }
        Page<PartnerCommissionRule> page = rules.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PartnerCommissionRuleService::toView));
    }

    @Transactional(readOnly = true)
    public PartnerCommissionRuleView get(UUID id) {
        return toView(findOrThrow(id));
    }

    /** Creates a new rule: ACTIVE and not the default. Becoming the default is a separate step ({@link #makeDefault}). */
    @Transactional
    public PartnerCommissionRuleView create(CreatePartnerCommissionRuleCommand command) {
        requireTotalShareWithinLimit(command.companySharePercent(), command.workerSharePercent());
        String name = command.name().strip();
        if (rules.existsByNameIgnoreCase(name)) {
            throw new ConflictException("A commission rule named '" + name + "' already exists.");
        }
        PartnerCommissionRule rule = new PartnerCommissionRule(name, blankToNull(command.description()),
                command.companySharePercent(), command.workerSharePercent(), command.monthlyCapPerCompany());
        return toView(rules.save(rule));
    }

    /** Relabels a rule (name and description, full replace). The commercial terms cannot be changed - create a new rule instead. */
    @Transactional
    public PartnerCommissionRuleView update(UUID id, UpdatePartnerCommissionRuleCommand command) {
        PartnerCommissionRule rule = findOrThrow(id);
        String name = command.name().strip();
        if (rules.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw new ConflictException("A commission rule named '" + name + "' already exists.");
        }
        rule.updateDetails(name, blankToNull(command.description()));
        return toView(rules.saveAndFlush(rule));
    }

    /**
     * Makes this rule the one default rule; the previous default (if any) stops being the default in the
     * same transaction. Calling it on the rule that is already the default changes nothing.
     *
     * <p>Order matters: the old default is switched off and FLUSHED (sent to the database) before the new
     * one is switched on, otherwise the database would briefly see two defaults and reject the change via
     * {@code uq_partner_commission_rule_default} - same flush-before-promote approach as
     * {@code CompanyAddressService.demoteCurrentPrimary}. If two Super Admins race, that index (or the
     * {@code @Version} check on the old default) makes the slower request fail with 409 instead of leaving
     * two defaults behind.</p>
     */
    @Transactional
    public PartnerCommissionRuleView makeDefault(UUID id) {
        PartnerCommissionRule rule = findForUpdateOrThrow(id);
        if (rule.isDefaultRule()) {
            return toView(rule);
        }
        if (rule.getStatus() != ActiveStatus.ACTIVE) {
            throw new BusinessRuleException("Only an ACTIVE commission rule can be the default. Activate it first.");
        }
        rules.findByDefaultRuleTrue().ifPresent(currentDefault -> {
            currentDefault.clearDefault();
            rules.saveAndFlush(currentDefault);
        });
        rule.markAsDefault();
        return toView(rules.saveAndFlush(rule));
    }

    /**
     * Sets an explicit status (never a blind toggle). The default rule cannot be deactivated, because new
     * partners are bound to it and would then have no usable rule - make another rule the default first.
     */
    @Transactional
    public PartnerCommissionRuleView updateStatus(UUID id, ActiveStatus status) {
        PartnerCommissionRule rule = findForUpdateOrThrow(id);
        if (status == ActiveStatus.INACTIVE && rule.isDefaultRule()) {
            throw new BusinessRuleException(
                    "The default commission rule cannot be deactivated. Make another rule the default first.");
        }
        if (status == ActiveStatus.ACTIVE) {
            rule.activate();
        } else {
            rule.deactivate();
        }
        return toView(rules.saveAndFlush(rule));
    }

    /** Both shares are percentages of the same service fee, so their sum can never exceed 100. */
    private static void requireTotalShareWithinLimit(BigDecimal companySharePercent, BigDecimal workerSharePercent) {
        BigDecimal total = companySharePercent.add(workerSharePercent);
        if (total.compareTo(MAX_TOTAL_SHARE_PERCENT) > 0) {
            throw new ValidationException("companySharePercent + workerSharePercent must not exceed 100 (got "
                    + total.toPlainString() + ").");
        }
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.strip() : null;
    }

    private PartnerCommissionRule findOrThrow(UUID id) {
        return rules.findById(id).orElseThrow(() -> new ResourceNotFoundException("Commission rule not found"));
    }

    private PartnerCommissionRule findForUpdateOrThrow(UUID id) {
        return rules.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Commission rule not found"));
    }

    private static PartnerCommissionRuleView toView(PartnerCommissionRule rule) {
        return new PartnerCommissionRuleView(rule.getId(), rule.getName(), rule.getDescription(),
                rule.getCompanySharePercent(), rule.getWorkerSharePercent(), rule.getMonthlyCapPerCompany(),
                rule.isDefaultRule(), rule.getStatus(), rule.getCreatedAt(), rule.getUpdatedAt());
    }
}
