package com.aarudh.export_management.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "app_users")
@Getter
public class AppUser {
    @Id
    private String username;

    @Version
    private Long version;

    @Setter
    @Column(nullable = false)
    private String passwordHash;

    @Setter
    private boolean enabled;

    @ManyToMany
    @JoinTable(name = "app_user_roles", joinColumns = @JoinColumn(name = "username"),
            inverseJoinColumns = @JoinColumn(name = "role_name"))
    private Set<AppRole> roles = new HashSet<>();

    protected AppUser() {}

    public AppUser(String username) {
        this.username = username;
    }
}
