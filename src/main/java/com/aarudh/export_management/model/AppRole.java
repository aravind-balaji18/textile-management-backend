package com.aarudh.export_management.model;

import com.aarudh.export_management.dto.Access.Permission;
import jakarta.persistence.*;
import lombok.Getter;

import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "app_roles")
@Getter
public class AppRole {
    @Id
    private String name;

    @Version
    private Long version;

    @ElementCollection
    @CollectionTable(name = "app_role_permissions", joinColumns = @JoinColumn(name = "role_name"))
    @Enumerated(EnumType.STRING)
    @Column(name = "permission", nullable = false)
    private Set<Permission> permissions = new HashSet<>();

    protected AppRole() {}

    public AppRole(String name, Set<Permission> permissions) {
        this.name = name;
        this.permissions.addAll(permissions);
    }
}
