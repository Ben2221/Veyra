package com.veyra.identity.account;

import com.veyra.platform.web.ApiException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Length is checked on the request. This rejects passwords that are long enough but easy to guess. */
@Component
public class PasswordPolicy {

    private final Set<String> commonPasswords;

    PasswordPolicy() throws IOException {
        commonPasswords = new ClassPathResource("common-passwords.txt")
                .getContentAsString(StandardCharsets.UTF_8).lines()
                .filter(line -> !line.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }

    public void check(String password, String email) {
        String candidate = password.toLowerCase(Locale.ROOT);
        boolean repeatsOneCharacter = candidate.chars().distinct().count() == 1;
        if (repeatsOneCharacter || commonPasswords.contains(candidate)
                || candidate.equals(User.normalizeEmail(email))) {
            throw ApiException.badRequest("PASSWORD_TOO_COMMON", "Choose a password that is harder to guess.");
        }
    }
}
