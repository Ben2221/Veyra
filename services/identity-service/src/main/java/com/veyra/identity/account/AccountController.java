package com.veyra.identity.account;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/account")
class AccountController {

    record UpdateAccountRequest(@NotBlank @Size(max = 100) String fullName) {
    }

    record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
            @NotBlank @Size(min = 12, max = 128) String newPassword) {
    }

    private final AccountService accounts;

    AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping
    AccountResponse get(@AuthenticationPrincipal Jwt token) {
        return AccountResponse.from(accounts.get(userId(token)));
    }

    @PutMapping
    AccountResponse update(@AuthenticationPrincipal Jwt token, @Valid @RequestBody UpdateAccountRequest request) {
        return AccountResponse.from(accounts.rename(userId(token), request.fullName()));
    }

    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal Jwt token, @Valid @RequestBody ChangePasswordRequest request) {
        accounts.changePassword(userId(token), request.currentPassword(), request.newPassword());
    }

    private static UUID userId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }
}
