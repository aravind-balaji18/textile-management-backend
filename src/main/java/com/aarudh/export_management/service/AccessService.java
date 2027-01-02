package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.Access.*;
import com.aarudh.export_management.model.AppRole;
import com.aarudh.export_management.model.AppUser;
import com.aarudh.export_management.repository.AppRoleRepository;
import com.aarudh.export_management.repository.AppUserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class AccessService {
    private static final String ADMIN = "ADMIN";
    private static final String STAFF = "STAFF";
    private static final Set<String> BUILT_IN = Set.of(ADMIN, STAFF);
    private static final Set<Permission> ASSIGNABLE = EnumSet.of(Permission.CREATE_CUSTOMER, Permission.EDIT_CUSTOMER);
    private final AppUserRepository users;
    private final AppRoleRepository roles;
    private final PasswordEncoder encoder;

    public void bootstrap(String username, String password) {
        if (users.count() != 0) return;
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalStateException("First startup requires STARTUP_ADMIN_USERNAME and STARTUP_ADMIN_PASSWORD.");
        }
        roles.save(new AppRole(ADMIN, EnumSet.allOf(Permission.class)));
        roles.save(new AppRole(STAFF, Set.of()));
        saveAccount(new SaveAccount(username, Set.of(ADMIN), true, password, null), "bootstrap");
    }

    @Transactional(readOnly = true)
    public Directory directory() {
        return new Directory(users.findAll(Sort.by("username")).stream().map(user ->
                new Account(user.getUsername(), user.getRoles().stream().map(AppRole::getName)
                        .collect(Collectors.toSet()), user.isEnabled(), user.getVersion())).toList(),
                roles.findAll(Sort.by("name")).stream().map(role -> new Role(role.getName(),
                        Set.copyOf(role.getPermissions()), BUILT_IN.contains(role.getName()), role.getVersion())).toList());
    }

    public void saveAccount(SaveAccount input, String actor) {
        String name = Objects.toString(input.username(), "").strip().toLowerCase(Locale.ROOT);
        require(name.matches("[a-z0-9][a-z0-9._@+-]{0,79}"), "Enter a valid username (up to 80 characters).");
        require(!name.equals(actor) || input.version() == null, "You cannot edit your own account.");
        require(input.roles() != null && !input.roles().isEmpty() && input.roles().stream().noneMatch(Objects::isNull),
                "Choose at least one role.");
        var assigned = roles.findAllById(input.roles());
        require(assigned.size() == input.roles().size(), "Unknown role.");
        var user = users.findById(name).orElseGet(() -> new AppUser(name));
        checkVersion(input.version(), user.getVersion());
        if (user.isEnabled() && user.getRoles().stream().anyMatch(role -> ADMIN.equals(role.getName()))
                && (!input.enabled() || !input.roles().contains(ADMIN))) {
            // Two administrators could otherwise disable each other at the same time.
            roles.findByName(ADMIN);
            require(users.existsByEnabledTrueAndRoles_NameAndUsernameNot(ADMIN, name),
                    "At least one administrator must remain enabled.");
        }
        String password = input.password();
        if (password != null || input.version() == null) {
            require(password != null && !password.isBlank() && password.length() >= 12
                    && password.getBytes(StandardCharsets.UTF_8).length <= 72,
                    "Passwords must be at least 12 characters and at most 72 UTF-8 bytes.");
            user.setPasswordHash(encoder.encode(password));
        }
        user.getRoles().clear();
        user.getRoles().addAll(assigned);
        user.setEnabled(input.enabled());
        users.saveAndFlush(user);
        log.info("Access: {} saved user {} enabled={} roles={}", actor, name, input.enabled(), input.roles());
    }

    public void saveRole(SaveRole input, String actor) {
        String name = Objects.toString(input.name(), "").strip().toUpperCase(Locale.ROOT);
        require(name.matches("[A-Z][A-Z0-9 _-]{0,49}"), "Enter a role name of up to 50 letters, digits, spaces, - or _.");
        require(!BUILT_IN.contains(name), "Built-in roles cannot be edited.");
        require(input.permissions() != null && ASSIGNABLE.containsAll(input.permissions()),
                "Only customer permissions can be granted to custom roles.");
        var role = roles.findById(name).orElseGet(() -> new AppRole(name, Set.of()));
        checkVersion(input.version(), role.getVersion());
        role.getPermissions().clear();
        role.getPermissions().addAll(input.permissions());
        roles.saveAndFlush(role);
        log.info("Access: {} saved role {} permissions={}", actor, name, input.permissions());
    }

    private static void checkVersion(Long requested, Long existing) {
        if (!Objects.equals(requested, existing)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Name already used or record changed. Refresh and retry.");
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
