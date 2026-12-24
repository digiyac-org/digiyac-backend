package com.digiyac.core.campus.controller;

import com.digiyac.core.campus.dto.CampusLandmarkResponse;
import com.digiyac.core.campus.dto.CreateLandmarkRequest;
import com.digiyac.core.campus.dto.CreateUniversityRequest;
import com.digiyac.core.campus.dto.UniversityResponse;
import com.digiyac.core.campus.dto.UpdateUniversityPricingRequest;
import com.digiyac.core.campus.service.CampusService;
import com.digiyac.core.common.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/campuses")
public class CampusController {

    private final CampusService campusService;

    public CampusController(CampusService campusService) {
        this.campusService = campusService;
    }

    @GetMapping
    public ApiResponse<List<UniversityResponse>> listActiveUniversities() {
        return ApiResponse.ok(campusService.listActiveUniversities());
    }

    @GetMapping("/all")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ApiResponse<List<UniversityResponse>> listAllUniversities() {
        return ApiResponse.ok(campusService.listAllUniversities());
    }

    @GetMapping("/{universityId}")
    public ApiResponse<UniversityResponse> getUniversity(@PathVariable UUID universityId) {
        return ApiResponse.ok(campusService.getUniversity(universityId));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<ApiResponse<UniversityResponse>> createUniversity(
            @Valid @RequestBody CreateUniversityRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("University created", campusService.createUniversity(request)));
    }

    @PatchMapping("/{universityId}/pricing")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ApiResponse<UniversityResponse> updatePricing(
            @PathVariable UUID universityId,
            @Valid @RequestBody UpdateUniversityPricingRequest request
    ) {
        return ApiResponse.ok(
                "Campus pricing updated",
                campusService.updateUniversityPricing(universityId, request)
        );
    }

    @GetMapping("/{universityId}/landmarks")
    public ApiResponse<List<CampusLandmarkResponse>> listLandmarks(@PathVariable UUID universityId) {
        return ApiResponse.ok(campusService.listLandmarks(universityId));
    }

    @PostMapping("/{universityId}/landmarks")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<ApiResponse<CampusLandmarkResponse>> createLandmark(
            @PathVariable UUID universityId,
            @Valid @RequestBody CreateLandmarkRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Campus landmark created", campusService.createLandmark(universityId, request)));
    }

    @DeleteMapping("/{universityId}/landmarks/{landmarkId}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ApiResponse<Void> deactivateLandmark(
            @PathVariable UUID universityId,
            @PathVariable UUID landmarkId
    ) {
        campusService.deactivateLandmark(universityId, landmarkId);
        return ApiResponse.ok("Campus landmark deactivated", null);
    }
}
