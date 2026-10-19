package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.security.SecurityUtils;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Filters of the customer list (GET /customers): role, data scope, active flag, type and search. */
public final class CustomerListSpecs {

    private CustomerListSpecs() {
    }

    /**
     * @param custtype "pppoe" = customers with a PPPoE account (or a legacy subscriber row of that
     *                 type), matching what the list shows as their type; any other value = a legacy
     *                 subscriber row of that type and no PPPoE account
     * @param search   case-insensitive part of the username, name, phone number or email
     */
    public static Specification<CustomerUser> listing(String role, SecurityUtils.DataScope scope,
                                                      Boolean isActive, String custtype, String search) {
        return (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            where.add(cb.equal(root.get("role"), role));
            switch (scope.level()) {
                case COMPANY -> where.add(cb.equal(root.get("companyId"), scope.companyId()));
                case STATION -> {
                    where.add(cb.equal(root.get("companyId"), scope.companyId()));
                    where.add(cb.equal(root.get("stationId"), scope.stationId()));
                }
                case NONE -> where.add(cb.disjunction());
                default -> { }
            }
            if (custtype == null || custtype.isBlank()) {
                // A TV-only customer is the guest login the TV portal creates (tv_<phone>, no
                // sign-in) and is listed under TV customers, not among registered accounts.
                Subquery<Long> pppoeAccount = query.subquery(Long.class);
                var acc = pppoeAccount.from(PppoeAccount.class);
                pppoeAccount.select(acc.get("customerIdxno")).where(cb.equal(acc.get("customerIdxno"), root.get("idxno")));
                where.add(cb.or(
                        cb.notLike(root.get("username"), "tv\\_%", '\\'),
                        cb.exists(pppoeAccount)));
            }
            if (isActive != null) {
                where.add(cb.equal(root.get("isActive"), isActive));
            }
            if (custtype != null && !custtype.isBlank()) {
                String type = custtype.trim().toLowerCase(Locale.ROOT);
                Subquery<Long> pppoe = query.subquery(Long.class);
                var account = pppoe.from(PppoeAccount.class);
                pppoe.select(account.get("customerIdxno")).where(cb.equal(account.get("customerIdxno"), root.get("idxno")));
                Subquery<Long> legacy = query.subquery(Long.class);
                var subscriber = legacy.from(Subscriber.class);
                legacy.select(subscriber.get("userIdxno")).where(
                        cb.equal(subscriber.get("userIdxno"), root.get("idxno")),
                        cb.equal(cb.lower(subscriber.get("custtype")), type));
                where.add("pppoe".equals(type)
                        ? cb.or(cb.exists(pppoe), cb.exists(legacy))
                        : cb.and(cb.exists(legacy), cb.not(cb.exists(pppoe))));
            }
            if (search != null && !search.isBlank()) {
                String like = "%" + search.trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                where.add(cb.or(
                        cb.like(cb.lower(root.get("username")), like, '\\'),
                        cb.like(cb.lower(root.get("fullName")), like, '\\'),
                        cb.like(cb.lower(root.get("firstname")), like, '\\'),
                        cb.like(cb.lower(root.get("otherName")), like, '\\'),
                        cb.like(cb.lower(root.get("phoneNumber")), like, '\\'),
                        cb.like(cb.lower(root.get("email")), like, '\\')));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
    }
}
