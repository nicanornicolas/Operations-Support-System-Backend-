package com.ikonex.ibs_api.notification.service;

import com.ikonex.ibs_api.notification.dto.NotificationProviderRequest;
import com.ikonex.ibs_api.notification.dto.NotificationProviderResponse;
import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import com.ikonex.ibs_api.notification.repository.NotificationProviderRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class NotificationProviderService {

    @Autowired
    private NotificationProviderRepository repository;

    @Autowired
    private EncryptionUtil encryptionUtil;

    @Transactional
    public NotificationProviderResponse create(NotificationProviderRequest request) {
     
        if (request.getFromEmail() != null && !request.getFromEmail().isBlank()) {
            repository.findByFromEmail(request.getFromEmail()).ifPresent(existing -> {
                throw new RuntimeException("A provider with email '" + request.getFromEmail() + "' already exists");
            });
        }

        NotificationProvider provider = NotificationProvider.builder()
                .channel(request.getChannel().toUpperCase())
                .providerName(request.getProviderName())
                .apiUrl(request.getApiUrl())
                .apiKey(request.getApiKey())
                .apiSecret(request.getApiSecret() != null ? encryptionUtil.encrypt(request.getApiSecret()) : null)
                .senderId(request.getSenderId())
                .fromEmail(request.getFromEmail())
                .fromName(request.getFromName())
                .isActive(request.getIsActive())
                .updatedAt(LocalDateTime.now())
                .build();

        return toResponse(repository.save(provider));
    }

    public List<NotificationProviderResponse> getAll() {
        return repository.findAll().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }


    public NotificationProviderResponse getById(Long id) {
        NotificationProvider provider = repository.findById(id) .orElseThrow(() -> new RuntimeException("Provider not found with id: " + id));
        return toResponse(provider);
    }

  
    public List<NotificationProviderResponse> getByChannel(String channel) {
        return repository.findByChannel(channel.toUpperCase()).stream()
                .map(this::toResponse) .collect(Collectors.toList());
    }

   
    @Transactional
    public NotificationProviderResponse update(Long id, NotificationProviderRequest request) {
        NotificationProvider provider = repository.findById(id)
                .orElseThrow(() -> new RuntimeException("Provider not found with id: " + id));

        provider.setChannel(request.getChannel().toUpperCase());
        provider.setProviderName(request.getProviderName());
        provider.setApiUrl(request.getApiUrl());
        provider.setApiKey(request.getApiKey());
        provider.setSenderId(request.getSenderId());
        provider.setFromEmail(request.getFromEmail());
        provider.setFromName(request.getFromName());
        provider.setIsActive(request.getIsActive());
        provider.setUpdatedAt(LocalDateTime.now());
    
        if (request.getApiSecret() != null && !request.getApiSecret().isBlank()) {
            provider.setApiSecret(encryptionUtil.encrypt(request.getApiSecret()));
        }
        return toResponse(repository.save(provider));
    }

    
    @Transactional
    public void delete(Long id) {
        if (!repository.existsById(id)) {
            throw new RuntimeException("Provider not found with id: " + id);
        }
        repository.deleteById(id);
    }

    
    public String getDecryptedSecret(Long id) {
        NotificationProvider provider = repository.findById(id) .orElseThrow(() -> new RuntimeException("Provider not found with id: " + id));
        return encryptionUtil.decrypt(provider.getApiSecret());
    }

    
    private NotificationProviderResponse toResponse(NotificationProvider p) {
        NotificationProviderResponse dto = new NotificationProviderResponse();
        dto.setIdxno(p.getIdxno());
        dto.setChannel(p.getChannel());
        dto.setProviderName(p.getProviderName());
        dto.setApiUrl(p.getApiUrl());
        // only the account that may change a provider sees its key
        dto.setApiKey(com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin() ? p.getApiKey() : null);
        dto.setSenderId(p.getSenderId());
        dto.setFromEmail(p.getFromEmail());
        dto.setFromName(p.getFromName());
        dto.setIsActive(p.getIsActive());
        dto.setCreatedAt(p.getCreatedAt());
        dto.setUpdatedAt(p.getUpdatedAt());
        return dto;
    }
}