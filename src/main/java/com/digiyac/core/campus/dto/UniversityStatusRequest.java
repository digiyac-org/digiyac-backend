package com.digiyac.core.campus.dto;

import jakarta.validation.constraints.NotNull;

public record UniversityStatusRequest(@NotNull Boolean active) {
}
