package com.ikonex.ibs_api.networkdiscovery.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ikonex.ibs_api.networkdiscovery.entity.NetworkCredential;

public interface NetworkCredentialRepository
        extends JpaRepository<NetworkCredential, Long> {

    Optional<NetworkCredential>
    findByProfileName(String profileName);
}