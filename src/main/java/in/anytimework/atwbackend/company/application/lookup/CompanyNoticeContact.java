package in.anytimework.atwbackend.company.application.lookup;

import java.util.UUID;

/**
 * Who to email about a payroll change that affects one company's vacancies (payroll redesign step 2d): the company's
 * name, and the name and email of its OWNER login. Returned only by {@link CompanyLookupService#noticeContacts}, for
 * an ACTIVE company with an ACTIVE owner, neither deleted.
 *
 * <p>The owner's email crosses the module boundary only for payroll's change notices (owner decision 26 Dec 2026:
 * each affected company's owner is emailed). {@link CompanySummary} still carries no owner details, so no other
 * caller picks them up by accident.</p>
 */
public record CompanyNoticeContact(UUID companyId, String companyName, String ownerName, String ownerEmail) {
}
