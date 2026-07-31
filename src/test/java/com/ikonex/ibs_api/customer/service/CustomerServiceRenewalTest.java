package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomerServiceRenewalTest {
    @Mock
    private CustomerUserRepository customerUserRepository;
    @Mock
    private SubscriberRepository subscriberRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private RadiusUserService radiusUserService;
    @InjectMocks
    private CustomerService customerService;

    @Test
    void renewExtendsFutureExpiryInsteadOfResettingFromNow() {
        LocalDateTime oldExpiry = LocalDateTime.now(ZoneId.of("Africa/Nairobi")).plusDays(18);
        CustomerUser user = CustomerUser.builder()
                .idxno(42L)
                .username("legacy-user")
                .userid("U-42")
                .password("encoded")
                .role("05")
                .firstname("Legacy")
                .isActive(true)
                .build();
        Subscriber subscriber = Subscriber.builder()
                .idxno(7L)
                .userIdxno(42L)
                .acno("AC-42")
                .packageName("10M/5M")
                .custtype("pppoe")
                .isSubActive(true)
                .expiryDate(oldExpiry)
                .build();

        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(user));
        when(subscriberRepository.findByUserIdxno(42L)).thenReturn(Optional.of(subscriber));
        when(subscriberRepository.save(any(Subscriber.class))).thenAnswer(invocation -> invocation.getArgument(0));

        customerService.renew(42L, 30, "DAYS");

        ArgumentCaptor<Subscriber> captor = ArgumentCaptor.forClass(Subscriber.class);
        verify(subscriberRepository).save(captor.capture());
        LocalDateTime newExpiry = captor.getValue().getExpiryDate();
        long secondsFromOldExpiry = Duration.between(oldExpiry.plusDays(30), newExpiry).abs().getSeconds();
        assertThat(secondsFromOldExpiry).isLessThan(60);
        assertThat(Duration.between(LocalDateTime.now(ZoneId.of("Africa/Nairobi")).plusDays(30), newExpiry).toDays())
                .isGreaterThanOrEqualTo(17);
        verify(radiusUserService).createUser("legacy-user", null, "10M/5M", newExpiry);
    }
}
