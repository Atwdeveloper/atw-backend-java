package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.wallet.domain.WalletWithdrawal;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One page of withdrawals for the lists, reading only the columns a list shows (build spec D5). It never selects the
 * encrypted account number, so a list never decrypts one: loading the entity would, because its converter runs on
 * every load. The filters are the same {@link Specification}s the service builds; the caller checks the sort and the
 * page first (a page that starts past {@link Integer#MAX_VALUE} rows is a 400 there). Joins the caller's transaction.
 */
@Component
class WithdrawalListQuery {

    private final EntityManager entityManager;

    WithdrawalListQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * The page of rows that match {@code specification}, in the pageable's order, then by id so that rows with the
     * same sort value keep their place from page to page. Two queries (the rows and the count); the count is skipped
     * when the first page is not full.
     */
    Page<Row> find(Specification<WalletWithdrawal> specification, Pageable pageable) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<WalletWithdrawal> root = query.from(WalletWithdrawal.class);
        query.multiselect(
                root.get("id").alias("id"),
                root.get("referenceNumber").alias("referenceNumber"),
                root.get("workerId").alias("workerId"),
                root.get("amount").alias("amount"),
                root.get("chargeAmount").alias("chargeAmount"),
                root.get("bankAmount").alias("bankAmount"),
                root.get("status").alias("status"),
                root.get("requestedAt").alias("requestedAt"),
                root.get("requestedByAdminId").alias("requestedByAdminId"),
                root.get("bankAccountLast4").alias("bankAccountLast4"),
                root.get("utr").alias("utr"),
                root.get("paidAt").alias("paidAt"),
                root.get("closedAt").alias("closedAt"),
                root.get("version").alias("version"));
        Predicate where = specification.toPredicate(root, query, cb);
        if (where != null) {
            query.where(where);
        }
        query.orderBy(orders(pageable.getSort(), root, cb));

        TypedQuery<Tuple> typed = entityManager.createQuery(query);
        if (pageable.isPaged()) {
            typed.setFirstResult(Math.toIntExact(pageable.getOffset()));
            typed.setMaxResults(pageable.getPageSize());
        }
        List<Row> rows = typed.getResultList().stream().map(WithdrawalListQuery::row).toList();
        return PageableExecutionUtils.getPage(rows, pageable, () -> count(specification));
    }

    private long count(Specification<WalletWithdrawal> specification) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> query = cb.createQuery(Long.class);
        Root<WalletWithdrawal> root = query.from(WalletWithdrawal.class);
        query.select(cb.count(root));
        Predicate where = specification.toPredicate(root, query, cb);
        if (where != null) {
            query.where(where);
        }
        return entityManager.createQuery(query).getSingleResult();
    }

    private static List<Order> orders(Sort sort, Root<WalletWithdrawal> root, CriteriaBuilder cb) {
        List<Order> orders = new ArrayList<>();
        for (Sort.Order order : sort) {
            Path<Object> path = root.get(order.getProperty());
            orders.add(order.isAscending() ? cb.asc(path) : cb.desc(path));
        }
        orders.add(cb.asc(root.get("id")));
        return orders;
    }

    private static Row row(Tuple tuple) {
        return new Row(
                tuple.get("id", UUID.class),
                tuple.get("referenceNumber", String.class),
                tuple.get("workerId", UUID.class),
                tuple.get("amount", BigDecimal.class),
                tuple.get("chargeAmount", BigDecimal.class),
                tuple.get("bankAmount", BigDecimal.class),
                tuple.get("status", WithdrawalStatus.class),
                tuple.get("requestedAt", Instant.class),
                tuple.get("requestedByAdminId", UUID.class),
                tuple.get("bankAccountLast4", String.class),
                tuple.get("utr", String.class),
                tuple.get("paidAt", Instant.class),
                tuple.get("closedAt", Instant.class),
                tuple.get("version", Long.class));
    }

    /** One withdrawal as a list shows it: no account number, only its last 4 characters. */
    record Row(UUID id, String referenceNumber, UUID workerId, BigDecimal amount, BigDecimal chargeAmount,
               BigDecimal bankAmount, WithdrawalStatus status, Instant requestedAt, UUID requestedByAdminId,
               String bankAccountLast4, String utr, Instant paidAt, Instant closedAt, long version) {
    }
}
