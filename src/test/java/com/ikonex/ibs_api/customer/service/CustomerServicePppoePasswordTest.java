package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Staff can read a customer's PPPoE login from RADIUS, only for a customer in their own company. */
@ExtendWith(MockitoExtension.class)
class CustomerServicePppoePasswordTest {

    @Mock private CustomerUserRepository customerUserRepository;
    @Mock private PppoeAccountRepository pppoeAccountRepository;
    @Mock private RadiusUserService radiusUserService;
    @InjectMocks private CustomerService customerService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String role, String companyId) {
        UserPrincipal principal = UserPrincipal.builder()
                .username("staff").role(role).companyId(companyId).companyScope(companyId).build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private CustomerUser customer(String companyId) {
        CustomerUser user = CustomerUser.builder().username("anwar.hassan").companyId(companyId).build();
        user.setIdxno(7L);
        when(customerUserRepository.findById(7L)).thenReturn(Optional.of(user));
        return user;
    }

    @Test
    void readsThePasswordOfThePppoeLoginFromRadius() {
        signIn("01", "CMP-ADR-001");
        customer("CMP-ADR-001");
        when(pppoeAccountRepository.findByCustomerIdxno(7L))
                .thenReturn(List.of(PppoeAccount.builder().username("anwar-pppoe").build()));
        when(radiusUserService.findCleartextPassword("anwar-pppoe")).thenReturn("s3cret");

        CustomerService.PppoeCredentials credentials = customerService.revealPppoeCredentials(7L);

        assertEquals("anwar-pppoe", credentials.username());
        assertEquals("s3cret", credentials.password());
    }

    @Test
    void aCustomerWithoutAnAccountUsesTheirOwnUsername() {
        signIn("01", "CMP-ADR-001");
        customer("CMP-ADR-001");
        when(pppoeAccountRepository.findByCustomerIdxno(7L)).thenReturn(List.of());
        when(radiusUserService.findCleartextPassword("anwar.hassan")).thenReturn("s3cret");

        assertEquals("anwar.hassan", customerService.revealPppoeCredentials(7L).username());
    }

    @Test
    void noPasswordInRadiusIsANotFound() {
        signIn("01", "CMP-ADR-001");
        customer("CMP-ADR-001");
        when(pppoeAccountRepository.findByCustomerIdxno(7L)).thenReturn(List.of());

        ApiException ex = assertThrows(ApiException.class, () -> customerService.revealPppoeCredentials(7L));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void anotherCompanysCustomerIsRefusedBeforeRadiusIsRead() {
        signIn("01", "CMP-BDK-001");
        customer("CMP-ADR-001");

        assertThrows(ApiException.class, () -> customerService.revealPppoeCredentials(7L));
        verify(radiusUserService, never()).findCleartextPassword(any());
    }
}
