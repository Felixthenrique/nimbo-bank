package com.nimbo.auth;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserLoginRepository extends JpaRepository<UserLogin, UUID> {

    Optional<UserLogin> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByAccountId(UUID accountId);
}
