package com.digiyac.core.delivery.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.dto.CompleteDeliveryRequest;
import com.digiyac.core.delivery.dto.ConfirmPickupRequest;
import com.digiyac.core.delivery.dto.CreateDeliveryOrderRequest;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.dto.DisputeOrderRequest;
import com.digiyac.core.delivery.dto.GeoLocationRequest;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.dto.PublicTrackingResponse;
import com.digiyac.core.delivery.service.DeliveryService;
import com.digiyac.core.identity.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/deliveries")
public class DeliveryController {

    private final DeliveryService deliveryService;

    public DeliveryController(DeliveryService deliveryService) {
        this.deliveryService = deliveryService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<OrderCreatedResponse>> create(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody CreateDeliveryOrderRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Delivery order created", deliveryService.createOrder(currentUser.userId(), request)));
    }

    @GetMapping("/track/{trackingCode}")
    public ApiResponse<PublicTrackingResponse> track(@PathVariable String trackingCode) {
        return ApiResponse.ok(deliveryService.trackByCode(trackingCode));
    }

    @GetMapping("/my")
    public ApiResponse<List<DeliveryOrderResponse>> myOrders(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(deliveryService.myOrders(currentUser.userId()));
    }

    @GetMapping("/runner/active")
    public ApiResponse<List<DeliveryOrderResponse>> runnerActiveOrders(
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(deliveryService.myActiveRunnerOrders(currentUser.userId()));
    }

    @GetMapping("/{orderId}")
    public ApiResponse<DeliveryOrderResponse> getOrder(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(deliveryService.getOrder(orderId, currentUser));
    }

    @PostMapping("/{orderId}/confirm-escrow")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ApiResponse<DeliveryOrderResponse> confirmEscrow(@PathVariable UUID orderId) {
        DeliveryOrderResponse updated = deliveryService.confirmEscrowPaymentStrict(orderId);
        String msg = updated.status() == OrderStatus.ASSIGNED
                ? "Escrow confirmed; courier assigned"
                : "Escrow confirmed; searching runner";
        return ApiResponse.ok(msg, updated);
    }

    @PostMapping("/{orderId}/pay-escrow")
    public ApiResponse<DeliveryOrderResponse> payEscrow(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        DeliveryOrderResponse updated = deliveryService.payEscrowAsRequester(orderId, currentUser.userId());
        return ApiResponse.ok("Escrow payment confirmed; courier assigned", updated);
    }

    @PostMapping("/{orderId}/accept")
    public ApiResponse<DeliveryOrderResponse> accept(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        DeliveryOrderResponse updated = deliveryService.acceptOrder(orderId, currentUser.userId());
        String msg = updated.status() == OrderStatus.AWAITING_PAYMENT
                ? "Courier matched; awaiting sender escrow"
                : "Order assigned";
        return ApiResponse.ok(msg, updated);
    }

    @PostMapping("/{orderId}/release")
    public ApiResponse<DeliveryOrderResponse> release(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(
                "Order released back to dispatch",
                deliveryService.releaseOrder(orderId, currentUser.userId())
        );
    }

    @PostMapping("/{orderId}/arrive-pickup")
    public ApiResponse<DeliveryOrderResponse> arrivePickup(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestBody GeoLocationRequest location
    ) {
        return ApiResponse.ok("Arrived at pickup", deliveryService.arriveAtPickup(orderId, currentUser.userId(), location));
    }

    @PostMapping("/{orderId}/pickup")
    public ApiResponse<DeliveryOrderResponse> confirmPickup(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody ConfirmPickupRequest request
    ) {
        return ApiResponse.ok("Package picked up", deliveryService.confirmPickup(orderId, currentUser.userId(), request));
    }

    @PostMapping("/{orderId}/arrive-dropoff")
    public ApiResponse<DeliveryOrderResponse> arriveDropoff(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestBody GeoLocationRequest location
    ) {
        return ApiResponse.ok("Arrived at drop-off; waiting timer started",
                deliveryService.arriveAtDropoff(orderId, currentUser.userId(), location));
    }

    @PostMapping("/{orderId}/complete")
    public ApiResponse<DeliveryOrderResponse> complete(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody CompleteDeliveryRequest request
    ) {
        return ApiResponse.ok("Delivery completed", deliveryService.completeDelivery(orderId, currentUser.userId(), request));
    }

    @PostMapping("/{orderId}/dispute")
    public ApiResponse<DeliveryOrderResponse> dispute(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody DisputeOrderRequest request
    ) {
        return ApiResponse.ok("Dispute opened", deliveryService.disputeOrder(orderId, currentUser, request));
    }

    @PostMapping("/{orderId}/cancel")
    public ApiResponse<DeliveryOrderResponse> cancel(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok("Order cancelled", deliveryService.cancelOrder(orderId, currentUser));
    }
}
