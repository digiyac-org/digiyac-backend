package com.digiyac.core.identity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AdminRunnerKycView(
        UUID userId,
        UUID universityId,
        String fullName,
        String phone,
        String email,
        String nationalIdNumber,
        TransportMode transportMode,
        String idDocumentUrl,
        String liveSelfieUrl,
        String guarantorPhone,
        RunnerKycStatus kycStatus,
        int trustTier,
        BigDecimal ratingAvg,
        boolean online,
        Instant createdAt
) {
}
