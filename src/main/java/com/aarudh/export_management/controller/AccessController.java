package com.aarudh.export_management.controller;

import com.aarudh.export_management.dto.Access.*;
import com.aarudh.export_management.security.AccountPrincipal;
import com.aarudh.export_management.service.AccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
@RequestMapping("/windows")
public class AccessController {
    private final AccessService access;

    @GetMapping("/auth/csrf")
    public String csrf(CsrfToken token) {
        return token.getToken();
    }

    @GetMapping("/auth/session")
    public Session session(@AuthenticationPrincipal AccountPrincipal principal, CsrfToken token) {
        return new Session(principal.getUsername(), principal.roles(), principal.permissions(), token.getToken());
    }

    @PreAuthorize("hasAuthority('MANAGE_USERS')")
    @GetMapping("/admin/access")
    public Directory directory() {
        return access.directory();
    }

    @PreAuthorize("hasAuthority('MANAGE_USERS')")
    @PostMapping("/admin/users")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveUser(@RequestBody SaveAccount input, @AuthenticationPrincipal AccountPrincipal actor) {
        access.saveAccount(input, actor.getUsername());
    }

    @PreAuthorize("hasAuthority('MANAGE_USERS')")
    @PostMapping("/admin/roles")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveRole(@RequestBody SaveRole input, @AuthenticationPrincipal AccountPrincipal actor) {
        access.saveRole(input, actor.getUsername());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<String> error(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(ex.getReason());
    }

    @ExceptionHandler({DataIntegrityViolationException.class, OptimisticLockingFailureException.class})
    public ResponseEntity<String> conflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body("Account or role changed. Refresh and retry.");
    }
}
