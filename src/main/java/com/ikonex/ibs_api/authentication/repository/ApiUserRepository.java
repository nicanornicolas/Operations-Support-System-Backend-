package com.ikonex.ibs_api.authentication.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ikonex.ibs_api.authentication.entity.ApiUser;

public interface ApiUserRepository
        extends JpaRepository<ApiUser, Long>
{
    Optional<ApiUser> findByUsername(String username);

    /** A system administrator by email (any letter case); the database keeps emails unique across accounts. */
    Optional<ApiUser> findFirstByEmailIgnoreCase(String email);
}