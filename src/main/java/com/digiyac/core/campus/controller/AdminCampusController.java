package com.digiyac.core.campus.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.campus.dto.CampusBoundaryRequest;
import com.digiyac.core.campus.dto.FareConfigRequest;
import com.digiyac.core.campus.dto.FareConfigResponse;
import com.digiyac.core.campus.dto.LandmarkRequest;
import com.digiyac.core.campus.dto.LandmarkResponse;
import com.digiyac.core.campus.dto.LandmarkStatusRequest;
import com.digiyac.core.campus.dto.UniversityRequest;
import com.digiyac.core.campus.dto.UniversityResponse;
import com.digiyac.core.campus.dto.UniversityStatusRequest;
import com.digiyac.core.campus.service.CampusService;
import com.digiyac.core.campus.service.FareConfigService;
import com.digiyac.core.campus.service.LandmarkService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminCampusController {

    private final CampusService campusService;
    private final LandmarkService landmarkService;
    private final FareConfigService fareConfigService;

    public AdminCampusController(
            CampusService campusService,
            LandmarkService landmarkService,
            FareConfigService fareConfigService
    ) {
        this.campusService = campusService;
        this.landmarkService = landmarkService;
        this.fareConfigService = fareConfigService;
    }

    @PostMapping("/universities")
    public ResponseEntity<ApiResponse<UniversityResponse>> createUniversity(
            @Valid @RequestBody UniversityRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("University created", campusService.create(request)));
    }

    @PutMapping("/universities/{universityId}")
    public ApiResponse<UniversityResponse> updateUniversity(
            @PathVariable UUID universityId,
            @Valid @RequestBody UniversityRequest request
    ) {
        return ApiResponse.ok("University updated", campusService.update(universityId, request));
    }

    @PatchMapping("/universities/{universityId}/status")
    public ApiResponse<UniversityResponse> setUniversityStatus(
            @PathVariable UUID universityId,
            @Valid @RequestBody UniversityStatusRequest request
    ) {
        return ApiResponse.ok("University status updated",
                campusService.setStatus(universityId, request));
    }

    @PutMapping("/universities/{universityId}/boundary")
    public ApiResponse<UniversityResponse> setUniversityBoundary(
            @PathVariable UUID universityId,
            @Valid @RequestBody CampusBoundaryRequest request
    ) {
        return ApiResponse.ok("Campus boundary updated",
                campusService.setBoundary(universityId, request));
    }

    @PostMapping("/universities/{universityId}/landmarks")
    public ResponseEntity<ApiResponse<LandmarkResponse>> createLandmark(
            @PathVariable UUID universityId,
            @Valid @RequestBody LandmarkRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Landmark created",
                        landmarkService.create(universityId, request)));
    }

    @PutMapping("/landmarks/{landmarkId}")
    public ApiResponse<LandmarkResponse> updateLandmark(
            @PathVariable UUID landmarkId,
            @Valid @RequestBody LandmarkRequest request
    ) {
        return ApiResponse.ok("Landmark updated", landmarkService.update(landmarkId, request));
    }

    @PatchMapping("/landmarks/{landmarkId}/status")
    public ApiResponse<LandmarkResponse> setLandmarkStatus(
            @PathVariable UUID landmarkId,
            @Valid @RequestBody LandmarkStatusRequest request
    ) {
        return ApiResponse.ok("Landmark status updated",
                landmarkService.setStatus(landmarkId, request));
    }

    @PostMapping("/universities/{universityId}/fare-config")
    public ResponseEntity<ApiResponse<FareConfigResponse>> createFareConfig(
            @PathVariable UUID universityId,
            @Valid @RequestBody FareConfigRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Fare configuration saved",
                        fareConfigService.createOrUpdate(universityId, request)));
    }

    @PutMapping("/universities/{universityId}/fare-config")
    public ApiResponse<FareConfigResponse> updateFareConfig(
            @PathVariable UUID universityId,
            @Valid @RequestBody FareConfigRequest request
    ) {
        return ApiResponse.ok("Fare configuration saved",
                fareConfigService.createOrUpdate(universityId, request));
    }
}
