package com.digiyac.core.identity;

import java.util.UUID;

public record RunnerEligibility(
        UUID runnerId,
        UUID universityId,
        int trustTier,
        TransportMode transportMode
) {
}
