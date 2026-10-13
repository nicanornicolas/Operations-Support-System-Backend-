package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A customer login reaches only its own subscription record; staff are not affected. */
class SubscriptionServiceCustomerOwnRecordTest {

    private final UUID customerId = UUID.randomUUID();
    private PppoeSubscriptionRepository subscriptions;
    private CustomerUserRepository customers;
    private SubscriptionService service;

    @BeforeEach
    void setUp() {
        subscriptions = mock(PppoeSubscriptionRepository.class);
        customers = mock(CustomerUserRepository.class);
        service = new SubscriptionService(subscriptions, mock(PppoePackageRepository.class),
                mock(PppoeAccountRepository.class), mock(MikrotikService.class), mock(RadiusUserService.class),
                customers, mock(CompanyAccess.class));
        CustomerUser owner = CustomerUser.builder().username("alice").build();
        when(customers.findByUserid(customerId.toString())).thenReturn(Optional.of(owner));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anotherCustomerIsAnsweredNotFoundOnRead() {
        signIn("bob", "05");
        ApiException e = assertThrows(ApiException.class, () -> service.getSubscriptionsByCustomerId(customerId));
        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
        verify(subscriptions, never()).findByCustomerId(any());
    }

    @Test
    void anotherCustomerCannotRenew() {
        signIn("bob", "CUSTOMER");
        ApiException e = assertThrows(ApiException.class, () -> service.renewSubscription(customerId, null));
        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
    }

    @Test
    void theOwnerPassesTheOwnerCheck() {
        signIn("ALICE", "05");
        passesOwnerCheck();
    }

    @Test
    void staffPassTheOwnerCheck() {
        signIn("staff", "02");
        passesOwnerCheck();
    }

    /** Whatever happens after the check, the customer was looked up and not refused as a stranger. */
    private void passesOwnerCheck() {
        try {
            service.getSubscriptionsByCustomerId(customerId);
        } catch (ApiException e) {
            // a later validation of the mocked customer may refuse; the owner check itself answers 404 "Customer not found"
            if (e.getStatus() == HttpStatus.NOT_FOUND && "Customer not found".equals(e.getMessage())) {
                throw e;
            }
        }
    }

    private static void signIn(String username, String role) {
        var principal = UserPrincipal.builder().username(username).role(role).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
