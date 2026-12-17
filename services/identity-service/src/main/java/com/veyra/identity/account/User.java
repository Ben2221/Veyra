package com.veyra.identity.account;

import com.veyra.platform.Ids;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User {

    @Id
    private UUID id;
    @Column(updatable = false)
    private String email;
    private String passwordHash;
    private String fullName;

    // Written only by UserRepository.recordFailedLogin and clearFailedLogins.
    @Column(insertable = false, updatable = false)
    private int failedLogins;
    @Column(insertable = false, updatable = false)
    private Instant lockedUntil;

    @Column(updatable = false)
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private Long version;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role")
    @Enumerated(EnumType.STRING)
    private Set<Role> roles = EnumSet.noneOf(Role.class);

    protected User() {
    }

    public User(String email, String passwordHash, String fullName, Set<Role> roles) {
        this.id = Ids.next();
        this.email = normalizeEmail(email);
        this.passwordHash = passwordHash;
        this.fullName = fullName;
        this.roles = EnumSet.copyOf(roles);
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public void rename(String newName) {
        this.fullName = newName;
        this.updatedAt = Instant.now();
    }

    public void changePasswordHash(String newHash) {
        this.passwordHash = newHash;
        this.updatedAt = Instant.now();
    }

    public void replaceRoles(Set<Role> newRoles) {
        this.roles.retainAll(newRoles);
        this.roles.addAll(newRoles);
        this.updatedAt = Instant.now();
    }

    public boolean isLockedAt(Instant time) {
        return lockedUntil != null && lockedUntil.isAfter(time);
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getFullName() {
        return fullName;
    }

    public int getFailedLogins() {
        return failedLogins;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Set<Role> getRoles() {
        return Set.copyOf(roles);
    }
}
