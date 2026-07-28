package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MikrotikServiceDisconnectTest {
    @Test
    void stringDisconnectDelegatesToAccountDisconnectWhenAccountExists() {
        PppoeAccountRepository accountRepository = mock(PppoeAccountRepository.class);
        PppoeAccount account = PppoeAccount.builder().username("existing-user-username").build();
        MikrotikService service = spy(new MikrotikService(
                mock(NetworkDeviceRepository.class),
                accountRepository,
                mock(AesEncryptionUtil.class),
                mock(MikrotikClient.class)
        ));
        when(accountRepository.findByUsername("existing-user-username")).thenReturn(Optional.of(account));
        doNothing().when(service).disconnectUser(account);

        service.disconnectUser("existing-user-username");

        verify(accountRepository).findByUsername("existing-user-username");
        verify(service).disconnectUser(account);
    }

    @Test
    void stringDisconnectThrowsWhenAccountDoesNotExist() {
        PppoeAccountRepository accountRepository = mock(PppoeAccountRepository.class);
        MikrotikService service = new MikrotikService(
                mock(NetworkDeviceRepository.class),
                accountRepository,
                mock(AesEncryptionUtil.class),
                mock(MikrotikClient.class)
        );
        when(accountRepository.findByUsername("missing-user")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.disconnectUser("missing-user"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing-user");
    }
}
