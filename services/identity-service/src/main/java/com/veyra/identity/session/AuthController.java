package com.veyra.identity.session;

import com.veyra.identity.IdentityProperties;
import com.veyra.identity.account.AccountResponse;
import com.veyra.identity.account.AccountService;
import com.veyra.identity.account.User;
import com.veyra.identity.security.AccessTokens;
import com.veyra.platform.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    static final String COOKIE = "veyra_refresh";

    record RegisterRequest(@NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 12, max = 128) String password,
            @NotBlank @Size(max = 100) String fullName) {
    }

    record LoginRequest(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 128) String password) {
    }

    record TokenResponse(String accessToken, String tokenType, long expiresIn) {
    }

    private final AccountService accounts;
    private final LoginService logins;
    private final SessionService sessions;
    private final AccessTokens accessTokens;
    private final boolean secureCookie;

    AuthController(AccountService accounts, LoginService logins, SessionService sessions, AccessTokens accessTokens,
            IdentityProperties properties) {
        this.accounts = accounts;
        this.logins = logins;
        this.sessions = sessions;
        this.accessTokens = accessTokens;
        this.secureCookie = properties.secureCookie();
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    AccountResponse register(@Valid @RequestBody RegisterRequest request) {
        return AccountResponse.from(accounts.register(request.email(), request.password(), request.fullName()));
    }

    @PostMapping("/login")
    ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        User user = logins.authenticate(request.email(), request.password());
        return tokens(user, sessions.start(user.getId()));
    }

    @PostMapping("/refresh")
    ResponseEntity<TokenResponse> refresh(@CookieValue(name = COOKIE, required = false) String refreshToken) {
        SessionService.IssuedToken issued = (refreshToken == null
                ? java.util.Optional.<SessionService.IssuedToken>empty()
                : sessions.rotate(refreshToken))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN",
                        "The session has ended. Sign in again."));
        // Loaded again, so that a role change takes effect at the next refresh.
        return tokens(accounts.get(issued.userId()), issued);
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String refreshToken) {
        if (refreshToken != null) {
            sessions.end(refreshToken);
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO))
                .build();
    }

    private ResponseEntity<TokenResponse> tokens(User user, SessionService.IssuedToken refreshToken) {
        Duration remaining = Duration.between(Instant.now(), refreshToken.expiresAt());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(refreshToken.value(), remaining))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new TokenResponse(accessTokens.issue(user), "Bearer", accessTokens.lifetime().toSeconds()));
    }

    private String cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(secureCookie)
                .sameSite("Strict")
                .path("/api/v1/auth")
                .maxAge(maxAge)
                .build()
                .toString();
    }
}
