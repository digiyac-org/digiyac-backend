package com.digiyac.core.identity.entity;

import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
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
public class UserEntity {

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
    private UserRole role = UserRole.CUSTOMER;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_tier", nullable = false, length = 32)
    private AccountTier accountTier = AccountTier.LIGHT;

    @Column(name = "is_suspended", nullable = false)
    private boolean suspended;

    @Column(name = "token_version", nullable = false)
    private long tokenVersion = 0L;

    @Column(name = "phone_verified_at")
    private Instant phoneVerifiedAt;

    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected UserEntity() {
    }

    public UserEntity(
            UUID universityId,
            String fullName,
            String phone,
            String email,
            String passwordHash,
            UserRole role,
            AccountTier accountTier
    ) {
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

    public void upgradeToStandard(UUID universityId, String fullName, String email, String passwordHash) {
        this.universityId = universityId;
        this.fullName = fullName;
        this.email = email;
        this.passwordHash = passwordHash;
        this.accountTier = AccountTier.STANDARD;
    }

    public void promoteToRunner() {
        if (this.role == UserRole.CUSTOMER) {
            this.role = UserRole.RUNNER;
        }
    }

    public void changePassword(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
        this.tokenVersion++;
    }

    public void incrementTokenVersion() {
        this.tokenVersion++;
    }

    public void markPhoneVerified(Instant verifiedAt) {
        if (verifiedAt != null && this.phoneVerifiedAt == null) {
            this.phoneVerifiedAt = verifiedAt;
        }
    }

    public void markEmailVerified(Instant verifiedAt) {
        if (verifiedAt != null && this.emailVerifiedAt == null) {
            this.emailVerifiedAt = verifiedAt;
        }
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public UUID getUniversityId() { return universityId; }
    public String getFullName() { return fullName; }
    public String getPhone() { return phone; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public UserRole getRole() { return role; }
    public AccountTier getAccountTier() { return accountTier; }
    public boolean isSuspended() { return suspended; }
    public void setSuspendedForTest(boolean suspended) { this.suspended = suspended; }
    public long getTokenVersion() { return tokenVersion; }
    public Instant getPhoneVerifiedAt() { return phoneVerifiedAt; }
    public Instant getEmailVerifiedAt() { return emailVerifiedAt; }
    public Instant getCreatedAt() { return createdAt; }

    public UserSummary toSummary() {
        return new UserSummary(
                id,
                universityId,
                fullName,
                phone,
                email,
                role,
                accountTier,
                suspended,
                phoneVerifiedAt != null,
                emailVerifiedAt != null
        );
    }

    public AuthenticatedUser toAuthenticatedUser() {
        return new AuthenticatedUser(id, role, universityId, phone);
    }
}
