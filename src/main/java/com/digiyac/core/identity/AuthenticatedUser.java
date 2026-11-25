package com.digiyac.core.identity;

import java.util.UUID;

public record AuthenticatedUser(
        UUID userId,
        UserRole role,
        UUID universityId,
        String phone
) {
}
