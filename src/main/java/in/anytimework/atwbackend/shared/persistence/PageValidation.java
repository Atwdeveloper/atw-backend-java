package in.anytimework.atwbackend.shared.persistence;

import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.springframework.data.domain.Pageable;

/**
 * Refuses a page that starts too far in, before the {@link Pageable} reaches a query. Spring accepts any whole number
 * as {@code page}, but a query can skip at most {@link Integer#MAX_VALUE} rows, and a page skips {@code page × size}
 * of them: {@code ?page=30000000} with the default size of 100 is 3 billion. JPA can't take such an offset, so the
 * request would fail as a 500 with a stack trace in the log. It is the caller's mistake, so it is a 400.
 *
 * <p>A list service calls {@link #assertOffsetFits} next to {@link SortValidation#assertSortable}, before any query.
 * </p>
 */
public final class PageValidation {

    private PageValidation() {
    }

    /**
     * Checks that the page starts at most {@link Integer#MAX_VALUE} rows in. An unpaged request always passes.
     *
     * @throws ValidationException when {@code page × size} is more than {@link Integer#MAX_VALUE} (400)
     */
    public static void assertOffsetFits(Pageable pageable) {
        if (pageable.isPaged() && pageable.getOffset() > Integer.MAX_VALUE) {
            throw new ValidationException("The page number is too large for this page size.");
        }
    }
}
