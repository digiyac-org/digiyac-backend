package com.digiyac.core.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "university_id")
    private UUID universityId;

    @Column(name = "full_name", nullable = false, length = 140)
    private String fullName;

    @Column(name = "phone", nullable = false, unique = true, length = 32)
    private String phone;

    @Column(name = "email", unique = true, length = 160)
    private String email;

    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 32)
    private UserRole role = UserRole.STUDENT;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_tier", nullable = false, length = 32)
    private AccountTier accountTier = AccountTier.LIGHT;

    @Column(name = "is_suspended", nullable = false)
    private boolean suspended;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected UserEntity() {
    }

    UserEntity(UUID universityId, String fullName, String phone, String email, String passwordHash, UserRole role, AccountTier accountTier) {
        this.universityId = universityId;
        this.fullName = fullName;
        this.phone = phone;
        this.email = email;
        this.passwordHash = passwordHash;
        this.role = role;
        this.accountTier = accountTier;
        this.suspended = false;
        this.createdAt = Instant.now();
    }

    void upgradeToStandard(UUID universityId, String fullName, String email, String passwordHash) {
        this.universityId = universityId;
        this.fullName = fullName;
        this.email = email;
        this.passwordHash = passwordHash;
        this.accountTier = AccountTier.STANDARD;
    }

    UUID getId() {
        return id;
    }

    void setIdForTest(UUID id) {
        this.id = id;
    }

    UUID getUniversityId() {
        return universityId;
    }

    String getFullName() {
        return fullName;
    }

    String getPhone() {
        return phone;
    }

    String getEmail() {
        return email;
    }

    String getPasswordHash() {
        return passwordHash;
    }

    UserRole getRole() {
        return role;
    }

    AccountTier getAccountTier() {
        return accountTier;
    }

    boolean isSuspended() {
        return suspended;
    }

    void setSuspendedForTest(boolean suspended) {
        this.suspended = suspended;
    }

    UserSummary toSummary() {
        return new UserSummary(id, universityId, fullName, phone, email, role, accountTier, suspended);
    }

    AuthenticatedUser toAuthenticatedUser() {
        return new AuthenticatedUser(id, role, universityId, phone);
    }
}
