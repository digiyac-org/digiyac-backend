package com.digiyac.core.comms.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.common.DomainException;
import com.digiyac.core.comms.dto.OrderChatMessageResponse;
import com.digiyac.core.comms.dto.OrderChatThreadResponse;
import com.digiyac.core.comms.dto.SendOrderChatMessageRequest;
import com.digiyac.core.comms.service.OrderChatService;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserSummary;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderChatController {

    private final OrderChatService orderChatService;
    private final IdentityFacade identityFacade;

    public OrderChatController(OrderChatService orderChatService, IdentityFacade identityFacade) {
        this.orderChatService = orderChatService;
        this.identityFacade = identityFacade;
    }

    @GetMapping("/{orderId}/chat")
    public ApiResponse<OrderChatThreadResponse> getChat(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(orderChatService.getThread(orderId, currentUser));
    }

    @GetMapping("/by-tracking/{trackingCode}/chat")
    public ApiResponse<OrderChatThreadResponse> getChatByTrackingCode(
            @PathVariable String trackingCode,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(orderChatService.getThreadByTrackingCode(trackingCode, currentUser));
    }

    @PostMapping("/{orderId}/chat")
    public ResponseEntity<ApiResponse<OrderChatMessageResponse>> sendMessage(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody SendOrderChatMessageRequest request
    ) {
        OrderChatMessageResponse saved = orderChatService.sendMessage(orderId, currentUser, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Message sent", saved));
    }

    @MessageMapping("/orders/{orderId}/chat")
    public void sendStompMessage(
            @DestinationVariable UUID orderId,
            @Valid @Payload(required = false) SendOrderChatMessageRequest request,
            Principal principal
    ) {
        if (principal == null || principal.getName() == null) {
            throw DomainException.unauthorized("Authentication required");
        }
        if (request == null) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Message body cannot be blank");
        }
        UUID userId;
        try {
            userId = UUID.fromString(principal.getName());
        } catch (IllegalArgumentException ex) {
            throw DomainException.unauthorized("Invalid WebSocket principal");
        }
        UserSummary activeUser = identityFacade.requireActiveUser(userId);
        orderChatService.sendMessageFromActiveUser(orderId, activeUser, request);
    }

    @MessageExceptionHandler(DomainException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ApiResponse<Void> handleDomainException(DomainException ex) {
        return ApiResponse.error(ex.getMessage());
    }

    @MessageExceptionHandler(MethodArgumentNotValidException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ApiResponse<Void> handleValidationException(MethodArgumentNotValidException ex) {
        FieldError fieldError = ex.getBindingResult() != null ? ex.getBindingResult().getFieldError() : null;
        String message = fieldError != null && fieldError.getDefaultMessage() != null
                ? fieldError.getDefaultMessage()
                : "Invalid chat message payload";
        return ApiResponse.error(message);
    }

    @MessageExceptionHandler({MessageConversionException.class, IllegalArgumentException.class})
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ApiResponse<Void> handlePayloadException(Exception ex) {
        return ApiResponse.error("Invalid chat message payload");
    }
}
