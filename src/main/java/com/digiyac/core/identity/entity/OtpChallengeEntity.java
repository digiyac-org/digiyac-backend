package com.digiyac.core.identity.entity;

import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;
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
@Table(name = "auth_otp_challenges")
public class OtpChallengeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 16)
    private OtpChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, length = 32)
    private OtpPurpose purpose;

    @Column(name = "destination", nullable = false, length = 160)
    private String destination;

    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verification_token_hash", unique = true, length = 64)
    private String verificationTokenHash;

    @Column(name = "verification_expires_at")
    private Instant verificationExpiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected OtpChallengeEntity() {
    }

    public OtpChallengeEntity(
            OtpChannel channel,
            OtpPurpose purpose,
            String destination,
            String codeHash,
            int maxAttempts,
            Instant expiresAt,
            Instant createdAt
    ) {
        this.channel = channel;
        this.purpose = purpose;
        this.destination = destination;
        this.codeHash = codeHash;
        this.failedAttempts = 0;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    public void recordFailedAttempt() {
        this.failedAttempts++;
    }

    public void markVerified(String verificationTokenHash, Instant verifiedAt, Instant verificationExpiresAt) {
        this.verifiedAt = verifiedAt;
        this.verificationTokenHash = verificationTokenHash;
        this.verificationExpiresAt = verificationExpiresAt;
    }

    public void markConsumed(Instant consumedAt) {
        this.consumedAt = consumedAt;
    }

    public boolean isLocked() {
        return failedAttempts >= maxAttempts;
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public OtpChannel getChannel() { return channel; }
    public OtpPurpose getPurpose() { return purpose; }
    public String getDestination() { return destination; }
    public String getCodeHash() { return codeHash; }
    public int getFailedAttempts() { return failedAttempts; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getVerifiedAt() { return verifiedAt; }
    public String getVerificationTokenHash() { return verificationTokenHash; }
    public Instant getVerificationExpiresAt() { return verificationExpiresAt; }
    public Instant getConsumedAt() { return consumedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
