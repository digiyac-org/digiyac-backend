package com.digiyac.core.dispatch.dto;

import java.time.Instant;
import java.util.UUID;

public record RunnerPresenceResponse(
        UUID runnerId,
        UUID universityId,
        boolean online,
        boolean cashBlocked,
        Instant heartbeatExpiresAt
) {
}
