package com.ikonex.ibs_api.notification.repository;

import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface NotificationProviderRepository extends JpaRepository<NotificationProvider, Long> {
    List<NotificationProvider> findByChannel(String channel);
    Optional<NotificationProvider> findByFromEmail(String fromEmail);
    Optional<NotificationProvider> findByChannelAndIsActiveTrue(String channel);
    List<NotificationProvider> findAllByIsActiveTrue(); 
    Optional<NotificationProvider> findFirstByChannelAndIsActive(String channel,Boolean isActive);
    Optional<NotificationProvider>findFirstByChannelAndProviderNameAndIsActive(String channel,String providerName,Boolean isActive);
}