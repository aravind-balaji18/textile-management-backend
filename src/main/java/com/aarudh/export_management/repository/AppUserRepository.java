package com.aarudh.export_management.repository;

import com.aarudh.export_management.model.AppUser;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AppUserRepository extends JpaRepository<AppUser, String> {
    @EntityGraph(attributePaths = {"roles", "roles.permissions"})
    Optional<AppUser> findByUsername(String username);

    boolean existsByEnabledTrueAndRoles_NameAndUsernameNot(String role, String username);
}
