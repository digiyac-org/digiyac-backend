package com.digiyac.core.geo.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.common.DomainException;
import com.digiyac.core.geo.dto.AdminGeoPlaceView;
import com.digiyac.core.geo.dto.CreateGeoPlaceRequest;
import com.digiyac.core.geo.repository.GeoPlaceCatalogRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/geo/places")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminGeoPlaceController {

    private final GeoPlaceCatalogRepository catalogRepository;

    public AdminGeoPlaceController(GeoPlaceCatalogRepository catalogRepository) {
        this.catalogRepository = catalogRepository;
    }

    @GetMapping
    public ApiResponse<List<AdminGeoPlaceView>> listPlaces(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "limit", defaultValue = "50") int limit
    ) {
        return ApiResponse.ok(catalogRepository.listPlaces(query, limit));
    }

    @PostMapping
    public ApiResponse<AdminGeoPlaceView> upsertPlace(@Valid @RequestBody CreateGeoPlaceRequest request) {
        return ApiResponse.ok("Place saved to DIGIYAC catalog", catalogRepository.upsertPlace(request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> deactivatePlace(@PathVariable UUID id) {
        if (!catalogRepository.deactivatePlace(id)) {
            throw new DomainException(HttpStatus.NOT_FOUND, "Place not found or already inactive");
        }
        return ApiResponse.ok("Place deactivated", null);
    }
}
