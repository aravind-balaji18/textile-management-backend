package com.aarudh.export_management.repository;

import com.aarudh.export_management.model.AppRole;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface AppRoleRepository extends JpaRepository<AppRole, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    AppRole findByName(String name);
}
