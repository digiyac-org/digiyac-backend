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
        boolean suspended
) {
}
