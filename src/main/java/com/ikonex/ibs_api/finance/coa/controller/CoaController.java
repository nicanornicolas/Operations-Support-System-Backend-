package com.ikonex.ibs_api.finance.coa.controller;

import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import com.ikonex.ibs_api.finance.coa.entity.ChartOfAccount;
import com.ikonex.ibs_api.finance.coa.repository.AccountBalanceProjection;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.repository.ChartOfAccountRepository;
import com.ikonex.ibs_api.finance.coa.repository.CoaSpecifications;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/finance/coa")
@RequiredArgsConstructor
public class CoaController {
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final ChartOfAccountRepository accountRepository;
    private final AccountPostingRepository postingRepository;
    private final AccountingService accountingService;
    private final ScopedQueryService scopedQueryService;

    @GetMapping({"", "/"})
    public Map<String, List<AccountNode>> getChartOfAccounts() {
        List<ChartOfAccount> accounts = accountRepository.findAll();
        Map<String, List<ChartOfAccount>> childrenByParent = accounts.stream()
                .filter(account -> account.getParentCode() != null)
                .collect(Collectors.groupingBy(ChartOfAccount::getParentCode));
        return accounts.stream()
                .filter(account -> account.getParentCode() == null)
                .map(account -> toNode(account, childrenByParent))
                .collect(Collectors.groupingBy(node -> node.type(), LinkedHashMap::new, Collectors.toList()));
    }

    @GetMapping("/balance")
    public List<AccountBalanceProjection> getBalances() {
        return accountingService.getAllBalances();
    }

    @GetMapping("/trial-balance")
    public Map<String, Object> getTrialBalance() {
        BigDecimal delta = accountingService.getTrialBalanceDelta();
        List<AccountBalanceProjection> balances = accountingService.getAllBalances();
        BigDecimal debits = balances.stream()
                .map(AccountBalanceProjection::getBalance)
                .filter(value -> value.signum() > 0)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credits = balances.stream()
                .map(AccountBalanceProjection::getBalance)
                .filter(value -> value.signum() < 0)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return Map.of(
                "delta", delta,
                "isBalanced", delta.compareTo(BigDecimal.ZERO) == 0,
                "debits", debits,
                "credits", credits,
                "accounts", balances
        );
    }

    @GetMapping("/postings")
    public ResponseEntity<List<AccountPosting>> getPostings(@RequestParam(required = false) UUID companyId,
                                            @RequestParam(required = false) String accountCode,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromDate,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toDate,
                                            Pageable pageable) {
        Specification<AccountPosting> rlsSpec = scopedQueryService.buildScopeSpecificationForUUID(companyId, null);
        Specification<AccountPosting> combinedSpec = rlsSpec
                .and(CoaSpecifications.hasAccountCode(accountCode))
                .and(CoaSpecifications.occurredBetween(fromDate, toDate));
        return ResponseEntity.ok(postingRepository.findAll(combinedSpec, pageable).getContent());
    }

    private AccountNode toNode(ChartOfAccount account, Map<String, List<ChartOfAccount>> childrenByParent) {
        List<AccountNode> children = childrenByParent.getOrDefault(account.getCode(), List.of()).stream()
                .map(child -> toNode(child, childrenByParent))
                .toList();
        return new AccountNode(account.getCode(), account.getName(), account.getType().name(), account.getParentCode(), children);
    }

    public record AccountNode(String code, String name, String type, String parentCode, List<AccountNode> children) {
    }
}
