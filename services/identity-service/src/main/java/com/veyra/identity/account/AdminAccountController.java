package com.veyra.identity.account;

import com.veyra.platform.web.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
class AdminAccountController {

    record ReplaceRolesRequest(@NotEmpty Set<Role> roles) {
    }

    private final AccountService accounts;

    AdminAccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/customers")
    PageResponse<AccountResponse> customers(
            @RequestParam(defaultValue = "") @Size(max = 100) String search,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        Page<User> result = accounts.findCustomers(search, page, size);
        return PageResponse.of(result.getContent().stream().map(AccountResponse::from).toList(),
                page, size, result.getTotalElements());
    }

    @GetMapping("/customers/{id}")
    AccountResponse customer(@PathVariable UUID id) {
        return AccountResponse.from(accounts.getCustomer(id));
    }

    @PutMapping("/users/{id}/roles")
    AccountResponse replaceRoles(@AuthenticationPrincipal Jwt token, @PathVariable UUID id,
            @Valid @RequestBody ReplaceRolesRequest request) {
        return AccountResponse.from(
                accounts.replaceRoles(UUID.fromString(token.getSubject()), id, request.roles()));
    }
}
