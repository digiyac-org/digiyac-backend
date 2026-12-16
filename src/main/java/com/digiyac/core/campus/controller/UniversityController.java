package com.digiyac.core.campus.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.campus.dto.FareConfigResponse;
import com.digiyac.core.campus.dto.LandmarkResponse;
import com.digiyac.core.campus.dto.UniversityResponse;
import com.digiyac.core.campus.service.CampusService;
import com.digiyac.core.campus.service.FareConfigService;
import com.digiyac.core.campus.service.LandmarkService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class UniversityController {

    private final CampusService campusService;
    private final LandmarkService landmarkService;
    private final FareConfigService fareConfigService;

    public UniversityController(
            CampusService campusService,
            LandmarkService landmarkService,
            FareConfigService fareConfigService
    ) {
        this.campusService = campusService;
        this.landmarkService = landmarkService;
        this.fareConfigService = fareConfigService;
    }

    @GetMapping("/universities")
    public ApiResponse<List<UniversityResponse>> listUniversities() {
        return ApiResponse.ok(campusService.list());
    }

    @GetMapping("/universities/{universityId}")
    public ApiResponse<UniversityResponse> getUniversity(@PathVariable UUID universityId) {
        return ApiResponse.ok(campusService.get(universityId));
    }

    @GetMapping("/universities/{universityId}/landmarks")
    public ApiResponse<List<LandmarkResponse>> listLandmarks(@PathVariable UUID universityId) {
        return ApiResponse.ok(landmarkService.list(universityId));
    }

    @GetMapping("/landmarks/{landmarkId}")
    public ApiResponse<LandmarkResponse> getLandmark(@PathVariable UUID landmarkId) {
        return ApiResponse.ok(landmarkService.get(landmarkId));
    }

    @GetMapping("/universities/{universityId}/fare-config")
    public ApiResponse<FareConfigResponse> getFareConfig(@PathVariable UUID universityId) {
        return ApiResponse.ok(fareConfigService.get(universityId));
    }
}
