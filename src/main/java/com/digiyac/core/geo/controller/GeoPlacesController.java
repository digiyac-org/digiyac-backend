package com.digiyac.core.geo.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.geo.dto.PlaceSuggestionDto;
import com.digiyac.core.geo.dto.ReverseGeocodeResponse;
import com.digiyac.core.geo.service.GeoPlacesService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/geo/places")
public class GeoPlacesController {

    private final GeoPlacesService geoPlacesService;

    public GeoPlacesController(GeoPlacesService geoPlacesService) {
        this.geoPlacesService = geoPlacesService;
    }

    @GetMapping("/search")
    public ApiResponse<List<PlaceSuggestionDto>> searchPlaces(
            @RequestParam(name = "q", defaultValue = "") String query,
            @RequestParam(name = "lat", required = false) Double biasLat,
            @RequestParam(name = "lng", required = false) Double biasLng,
            @RequestParam(name = "limit", defaultValue = "6") int limit,
            @RequestParam(name = "sessionToken", required = false) String sessionToken
    ) {
        return ApiResponse.ok(geoPlacesService.searchPlaces(query, biasLat, biasLng, limit, sessionToken));
    }

    @GetMapping("/details")
    public ApiResponse<PlaceSuggestionDto> getPlaceDetails(
            @RequestParam(name = "placeId") String placeId,
            @RequestParam(name = "sessionToken", required = false) String sessionToken
    ) {
        return ApiResponse.ok(geoPlacesService.getPlaceDetails(placeId, sessionToken));
    }

    @GetMapping("/reverse")
    public ApiResponse<ReverseGeocodeResponse> reverseGeocode(
            @RequestParam(name = "lat") double lat,
            @RequestParam(name = "lng") double lng
    ) {
        return ApiResponse.ok(geoPlacesService.reverseGeocode(lat, lng));
    }
}
