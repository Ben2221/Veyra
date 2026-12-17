package com.veyra.identity.session;

import com.veyra.identity.IdentityProperties;
import com.veyra.identity.account.User;
import com.veyra.identity.account.UserRepository;
import com.veyra.platform.web.ApiException;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Checks credentials. Not transactional as a whole, so that no database connection is held
 * while the password is hashed.
 */
@Service
class LoginService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final IdentityProperties properties;
    private final String decoyHash;

    LoginService(UserRepository users, PasswordEncoder passwordEncoder, IdentityProperties properties) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.decoyHash = passwordEncoder.encode("no account uses this");
    }

    /**
     * Unknown address, wrong password and locked account all give the same answer after the
     * same work, so that the response does not reveal which accounts exist.
     */
    User authenticate(String email, String password) {
        Optional<User> found = users.findByEmail(User.normalizeEmail(email));
        boolean matches = passwordEncoder.matches(password, found.map(User::getPasswordHash).orElse(decoyHash));
        Instant now = Instant.now();

        if (found.isEmpty() || found.get().isLockedAt(now)) {
            throw invalidCredentials();
        }
        User user = found.get();
        if (!matches) {
            users.recordFailedLogin(user.getId(), properties.maxFailedLogins(), now.plus(properties.lockDuration()));
            throw invalidCredentials();
        }
        if (user.getFailedLogins() > 0) {
            users.clearFailedLogins(user.getId());
        }
        return user;
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                "The email or password is not correct.");
    }
}
