package com.digiyac.core.campus.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CampusBoundaryRequest(
        @NotEmpty @Size(min = 4) @Valid List<BoundaryPointRequest> points
) {
}
