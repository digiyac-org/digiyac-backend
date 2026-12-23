package com.digiyac.core.identity.entity;

import com.digiyac.core.identity.RunnerKycStatus;
import com.digiyac.core.identity.TransportMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "runner_profiles")
public class RunnerProfileEntity {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "university_id", nullable = false)
    private UUID universityId;

    @Column(name = "national_id_number", nullable = false, length = 64)
    private String nationalIdNumber;

    @Column(name = "bank_account_hash", nullable = false, unique = true, length = 128)
    private String bankAccountHash;

    @Column(name = "id_document_url", nullable = false)
    private String idDocumentUrl;

    @Column(name = "live_selfie_url", nullable = false)
    private String liveSelfieUrl;

    @Column(name = "guarantor_phone", nullable = false, length = 32)
    private String guarantorPhone;

    @Enumerated(EnumType.STRING)
    @Column(name = "transport_mode", nullable = false, length = 24)
    private TransportMode transportMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "kyc_status", nullable = false, length = 24)
    private RunnerKycStatus kycStatus = RunnerKycStatus.PENDING_APPROVAL;

    @Column(name = "trust_tier", nullable = false)
    private int trustTier = 1;

    @Column(name = "rating_avg", nullable = false, precision = 3, scale = 2)
    private BigDecimal ratingAvg = new BigDecimal("5.00");

    @Column(name = "is_online", nullable = false)
    private boolean online;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected RunnerProfileEntity() {
    }

    public RunnerProfileEntity(
            UUID userId,
            UUID universityId,
            String nationalIdNumber,
            String bankAccountHash,
            String idDocumentUrl,
            String liveSelfieUrl,
            String guarantorPhone,
            TransportMode transportMode
    ) {
        this.userId = userId;
        this.universityId = universityId;
        this.nationalIdNumber = nationalIdNumber;
        this.bankAccountHash = bankAccountHash;
        this.idDocumentUrl = idDocumentUrl;
        this.liveSelfieUrl = liveSelfieUrl;
        this.guarantorPhone = guarantorPhone;
        this.transportMode = transportMode;
        this.kycStatus = RunnerKycStatus.PENDING_APPROVAL;
        this.trustTier = 1;
        this.ratingAvg = new BigDecimal("5.00");
        this.online = false;
        this.createdAt = Instant.now();
    }

    public UUID getUserId() { return userId; }
    public UUID getUniversityId() { return universityId; }
    public String getNationalIdNumber() { return nationalIdNumber; }
    public String getBankAccountHash() { return bankAccountHash; }
    public String getIdDocumentUrl() { return idDocumentUrl; }
    public String getLiveSelfieUrl() { return liveSelfieUrl; }
    public String getGuarantorPhone() { return guarantorPhone; }
    public TransportMode getTransportMode() { return transportMode; }
    public RunnerKycStatus getKycStatus() { return kycStatus; }
    public void updateKycStatus(RunnerKycStatus kycStatus) {
        this.kycStatus = kycStatus;
        if (kycStatus != RunnerKycStatus.APPROVED) {
            this.online = false;
        }
    }
    public void resubmit(
            UUID universityId,
            String nationalIdNumber,
            String bankAccountHash,
            String idDocumentUrl,
            String liveSelfieUrl,
            String guarantorPhone,
            TransportMode transportMode
    ) {
        this.universityId = universityId;
        this.nationalIdNumber = nationalIdNumber;
        this.bankAccountHash = bankAccountHash;
        this.idDocumentUrl = idDocumentUrl;
        this.liveSelfieUrl = liveSelfieUrl;
        this.guarantorPhone = guarantorPhone;
        this.transportMode = transportMode;
        this.kycStatus = RunnerKycStatus.PENDING_APPROVAL;
        this.online = false;
    }
    public void setKycStatusForTest(RunnerKycStatus kycStatus) { this.kycStatus = kycStatus; }
    public int getTrustTier() { return trustTier; }
    public BigDecimal getRatingAvg() { return ratingAvg; }
    public boolean isOnline() { return online; }
    public Instant getCreatedAt() { return createdAt; }
}
