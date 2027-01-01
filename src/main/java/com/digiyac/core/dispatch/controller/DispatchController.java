package com.digiyac.core.dispatch.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import com.digiyac.core.dispatch.dto.RunnerPresenceRequest;
import com.digiyac.core.dispatch.dto.RunnerPresenceResponse;
import com.digiyac.core.dispatch.service.DispatchService;
import com.digiyac.core.identity.AuthenticatedUser;
import jakarta.validation.Valid;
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
@RequestMapping("/api/v1/dispatch")
public class DispatchController {

    private final DispatchService dispatchService;

    public DispatchController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @GetMapping("/presence/me")
    public ApiResponse<RunnerPresenceResponse> myPresence(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam UUID universityId
    ) {
        return ApiResponse.ok(dispatchService.getPresence(currentUser.userId(), universityId));
    }

    @PostMapping("/presence/online")
    public ApiResponse<RunnerPresenceResponse> goOnline(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody RunnerPresenceRequest request
    ) {
        return ApiResponse.ok("Courier online", dispatchService.goOnline(currentUser.userId(), request));
    }

    @PostMapping("/presence/heartbeat")
    public ApiResponse<RunnerPresenceResponse> heartbeat(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody RunnerPresenceRequest request
    ) {
        return ApiResponse.ok("Heartbeat recorded", dispatchService.heartbeat(currentUser.userId(), request));
    }

    @PostMapping("/telemetry")
    public ApiResponse<RunnerPresenceResponse> recordTelemetry(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody RunnerPresenceRequest request
    ) {
        return ApiResponse.ok("Telemetry recorded", dispatchService.recordTelemetry(currentUser.userId(), request));
    }

    @PostMapping("/presence/offline")
    public ApiResponse<RunnerPresenceResponse> goOffline(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam UUID universityId
    ) {
        return ApiResponse.ok("Courier offline", dispatchService.goOffline(currentUser.userId(), universityId));
    }

    @GetMapping("/offers/my")
    public ApiResponse<List<DispatchOfferResponse>> myOffers(
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(dispatchService.listActiveOffersForRunner(currentUser.userId()));
    }

    @PostMapping("/offers/{offerId}/decline")
    public ApiResponse<Void> declineOffer(
            @PathVariable UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        dispatchService.declineOffer(offerId, currentUser.userId());
        return ApiResponse.ok("Dispatch offer declined", null);
    }
}
