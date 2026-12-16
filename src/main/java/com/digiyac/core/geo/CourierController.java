package com.digiyac.core.geo;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.dispatch.dto.AvailabilityRequest;
import com.digiyac.core.dispatch.dto.CourierAvailabilityResponse;
import com.digiyac.core.dispatch.dto.CourierLocationRequest;
import com.digiyac.core.identity.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/courier")
public class CourierController {

    private final CourierLocationService courierLocationService;

    public CourierController(CourierLocationService courierLocationService) {
        this.courierLocationService = courierLocationService;
    }

    @PostMapping("/location")
    public ApiResponse<Void> updateLocation(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody CourierLocationRequest request
    ) {
        courierLocationService.updateLocation(currentUser.userId(), request);
        return ApiResponse.ok("Courier location updated", null);
    }

    @PutMapping("/availability")
    public ApiResponse<CourierAvailabilityResponse> setAvailability(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody AvailabilityRequest request
    ) {
        return ApiResponse.ok("Courier availability updated",
                courierLocationService.setAvailability(currentUser.userId(), request));
    }

    @GetMapping("/availability")
    public ApiResponse<CourierAvailabilityResponse> getAvailability(
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(
                courierLocationService.getAvailability(currentUser.userId()));
    }
}
