package com.veyra.identity.account;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AccountResponse(UUID id, String email, String fullName, List<Role> roles, Instant createdAt) {

    public static AccountResponse from(User user) {
        return new AccountResponse(user.getId(), user.getEmail(), user.getFullName(),
                user.getRoles().stream().sorted().toList(), user.getCreatedAt());
    }
}
