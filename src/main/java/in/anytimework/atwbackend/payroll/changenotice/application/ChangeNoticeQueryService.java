package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNotice;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRecipientRepository;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRepository;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The admin read side of the payroll change notices (payroll redesign step 2d): the notices, newest first by default,
 * filtered by change kind and notice kind, and one notice with the companies it told. Read-only.
 */
@Service
public class ChangeNoticeQueryService {

    /** The fields the list can be sorted by. */
    static final Set<String> ALLOWED_SORT = Set.of("createdAt", "effectiveFrom", "completedAt", "title");

    private final PayrollChangeNoticeRepository notices;
    private final PayrollChangeNoticeRecipientRepository recipients;

    public ChangeNoticeQueryService(PayrollChangeNoticeRepository notices,
                                    PayrollChangeNoticeRecipientRepository recipients) {
        this.notices = notices;
        this.recipients = recipients;
    }

    /**
     * A page of notices.
     *
     * @param sourceKind only notices about this kind of change; {@code null} for every kind
     * @param noticeKind only notices of this kind; {@code null} for every kind
     */
    @Transactional(readOnly = true)
    public PageResponse<ChangeNoticeView> list(ChangeSourceKind sourceKind, ChangeNoticeKind noticeKind,
                                               Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<PayrollChangeNotice>> predicates = new ArrayList<>();
        if (sourceKind != null) {
            predicates.add((root, query, cb) -> cb.equal(root.get("sourceKind"), sourceKind));
        }
        if (noticeKind != null) {
            predicates.add((root, query, cb) -> cb.equal(root.get("noticeKind"), noticeKind));
        }
        Page<PayrollChangeNotice> page = notices.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(ChangeNoticeView::of));
    }

    /**
     * One notice with the companies it told, by company name.
     *
     * @throws ResourceNotFoundException when no notice has this id
     */
    @Transactional(readOnly = true)
    public ChangeNoticeDetailView get(UUID id) {
        PayrollChangeNotice notice = notices.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payroll change notice not found"));
        List<ChangeNoticeDetailView.RecipientView> told = recipients.findByNoticeIdOrderByCompanyNameAscCompanyIdAsc(id)
                .stream()
                .map(r -> new ChangeNoticeDetailView.RecipientView(r.getCompanyId(), r.getCompanyName(), r.getEmail(),
                        r.getVacancyCount(), r.getQueuedAt()))
                .toList();
        return new ChangeNoticeDetailView(ChangeNoticeView.of(notice), told);
    }
}
