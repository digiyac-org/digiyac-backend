package com.digiyac.core.delivery.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.delivery.dto.BookCorridorTripRequest;
import com.digiyac.core.delivery.dto.CreateTravelerTripRequest;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.dto.TravelerTripResponse;
import com.digiyac.core.delivery.service.TravelerTripService;
import com.digiyac.core.identity.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
@RequestMapping("/api/v1/corridor/trips")
public class TravelerTripController {

    private final TravelerTripService travelerTripService;

    public TravelerTripController(TravelerTripService travelerTripService) {
        this.travelerTripService = travelerTripService;
    }

    @GetMapping
    public ApiResponse<List<TravelerTripResponse>> searchOpenTrips(
            @RequestParam(required = false) String originCity,
            @RequestParam(required = false) String destinationCity
    ) {
        return ApiResponse.ok(travelerTripService.searchOpenTrips(originCity, destinationCity));
    }

    @GetMapping("/my")
    public ApiResponse<List<TravelerTripResponse>> myTrips(
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(travelerTripService.myTrips(currentUser.userId()));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<TravelerTripResponse>> createTrip(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody CreateTravelerTripRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Traveler trip posted", travelerTripService.createTrip(currentUser.userId(), request)));
    }

    @PostMapping("/{tripId}/book")
    public ResponseEntity<ApiResponse<OrderCreatedResponse>> bookTrip(
            @PathVariable UUID tripId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody BookCorridorTripRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Corridor parcel booked with escrow protection",
                        travelerTripService.bookTrip(tripId, currentUser.userId(), request)));
    }

    @PostMapping("/{tripId}/cancel")
    public ApiResponse<TravelerTripResponse> cancelTrip(
            @PathVariable UUID tripId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok("Traveler trip cancelled", travelerTripService.cancelTrip(tripId, currentUser.userId()));
    }
}
