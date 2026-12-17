package com.veyra.identity.account;

import com.veyra.identity.session.SessionService;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.web.ApiException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final SessionService sessions;
    private final AuditLog audit;

    AccountService(UserRepository users, PasswordEncoder passwordEncoder, PasswordPolicy passwordPolicy,
            SessionService sessions, AuditLog audit) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.sessions = sessions;
        this.audit = audit;
    }

    /**
     * Always creates a CUSTOMER. If two requests register one address at the same time, the
     * unique index rejects the second one.
     */
    @Transactional
    public User register(String email, String password, String fullName) {
        passwordPolicy.check(password, email);
        if (users.existsByEmail(User.normalizeEmail(email))) {
            throw ApiException.conflict("EMAIL_ALREADY_REGISTERED", "An account with this email already exists.");
        }
        return users.save(new User(email, passwordEncoder.encode(password), fullName.strip(), Set.of(Role.CUSTOMER)));
    }

    @Transactional(readOnly = true)
    public User get(UUID id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("The account"));
    }

    @Transactional
    public User rename(UUID id, String fullName) {
        User user = get(id);
        user.rename(fullName.strip());
        return user;
    }

    /** Ends every session, because the old password may have been known to someone else. */
    @Transactional
    public void changePassword(UUID id, String currentPassword, String newPassword) {
        User user = get(id);
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw ApiException.badRequest("CURRENT_PASSWORD_INCORRECT", "The current password is not correct.");
        }
        passwordPolicy.check(newPassword, user.getEmail());
        user.changePasswordHash(passwordEncoder.encode(newPassword));
        sessions.revokeAll(id);
        audit.record(id, "PASSWORD_CHANGED", id, Map.of());
    }

    @Transactional(readOnly = true)
    public Page<User> findCustomers(String search, int page, int size) {
        // The wildcards of LIKE have no special meaning for the person searching.
        String literal = search.strip().toLowerCase(java.util.Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return users.findByRole(Role.CUSTOMER, literal,
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
    }

    @Transactional(readOnly = true)
    public User getCustomer(UUID id) {
        return users.findById(id).filter(user -> user.getRoles().contains(Role.CUSTOMER))
                .orElseThrow(() -> ApiException.notFound("The customer"));
    }

    @Transactional
    public User replaceRoles(UUID actorId, UUID userId, Set<Role> roles) {
        if (actorId.equals(userId) && !roles.contains(Role.ADMIN)) {
            throw ApiException.conflict("CANNOT_REMOVE_OWN_ADMIN_ROLE",
                    "Another administrator must remove your administrator role.");
        }
        User user = get(userId);
        Set<Role> before = user.getRoles();
        user.replaceRoles(roles);
        audit.record(actorId, "ROLES_CHANGED", userId, Map.of("before", before, "after", roles));
        return user;
    }
}
