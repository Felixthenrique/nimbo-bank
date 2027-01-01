package com.nimbo.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserLoginRepository extends JpaRepository<UserLogin, UUID> {

    Optional<UserLogin> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByAccountId(UUID accountId);
}
