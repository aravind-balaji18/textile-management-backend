package com.aarudh.export_management.security;

import com.aarudh.export_management.dto.Access.Permission;
import com.aarudh.export_management.model.AppRole;
import com.aarudh.export_management.model.AppUser;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

import java.util.Set;
import java.util.stream.Collectors;

public final class AccountPrincipal extends User {
    private final long version;
    private final Set<String> roles;
    private final Set<Permission> permissions;

    AccountPrincipal(AppUser user) {
        this(user, user.getRoles().stream().flatMap(role -> role.getPermissions().stream())
                .collect(Collectors.toUnmodifiableSet()));
    }

    private AccountPrincipal(AppUser user, Set<Permission> permissions) {
        super(user.getUsername(), user.getPasswordHash(), user.isEnabled(), true, true, true,
                permissions.stream().map(p -> new SimpleGrantedAuthority(p.name())).toList());
        this.permissions = permissions;
        this.version = user.getVersion();
        this.roles = user.getRoles().stream().map(AppRole::getName).collect(Collectors.toUnmodifiableSet());
    }

    public Set<String> roles() {
        return roles;
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    boolean matches(AppUser user) {
        if (!user.isEnabled() || version != user.getVersion()) return false;
        var current = new AccountPrincipal(user);
        return roles.equals(current.roles) && permissions.equals(current.permissions);
    }
}
