package com.digiyac.core.identity;

import java.util.UUID;

public record UserSummary(
        UUID id,
        UUID universityId,
        String fullName,
        String phone,
        String email,
        UserRole role,
        AccountTier accountTier,
        boolean suspended,
        boolean phoneVerified,
        boolean emailVerified
) {
    public UserSummary(
            UUID id,
            UUID universityId,
            String fullName,
            String phone,
            String email,
            UserRole role,
            AccountTier accountTier,
            boolean suspended
    ) {
        this(id, universityId, fullName, phone, email, role, accountTier, suspended, false, false);
    }
}
