package com.veyra.identity.account;

import com.veyra.identity.IdentityProperties;
import com.veyra.platform.audit.AuditLog;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/** Without this nobody could ever grant the ADMIN role. Does nothing once an administrator exists. */
@Component
class FirstAdministrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FirstAdministrator.class);

    private final IdentityProperties properties;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AuditLog audit;

    FirstAdministrator(IdentityProperties properties, UserRepository users, PasswordEncoder passwordEncoder,
            AuditLog audit) {
        this.properties = properties;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        if (!StringUtils.hasText(properties.adminEmail()) || !StringUtils.hasText(properties.adminPassword())
                || users.existsByRole(Role.ADMIN)) {
            return;
        }
        User admin = users.save(new User(properties.adminEmail(), passwordEncoder.encode(properties.adminPassword()),
                "Veyra Administrator", Set.of(Role.ADMIN)));
        audit.record(null, "FIRST_ADMINISTRATOR_CREATED", admin.getId(), Map.of());
        log.info("Created the first administrator account");
    }
}
