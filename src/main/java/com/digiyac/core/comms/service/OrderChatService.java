package com.digiyac.core.comms.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.comms.ChatParticipantRole;
import com.digiyac.core.comms.dto.OrderChatMessageResponse;
import com.digiyac.core.comms.dto.OrderChatThreadResponse;
import com.digiyac.core.comms.dto.SendOrderChatMessageRequest;
import com.digiyac.core.comms.entity.OrderChatMessageEntity;
import com.digiyac.core.comms.repository.OrderChatMessageRepository;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.port.DeliveryChatOrderView;
import com.digiyac.core.delivery.port.DeliveryChatPort;
import com.digiyac.core.dispatch.config.OrderChatSubscriptionAuthorizer;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class OrderChatService implements OrderChatSubscriptionAuthorizer {

    private final OrderChatMessageRepository messageRepository;
    private final DeliveryChatPort deliveryChatPort;
    private final IdentityFacade identityFacade;
    private final SimpMessagingTemplate messagingTemplate;
    private final Clock clock;

    @Autowired
    public OrderChatService(
            OrderChatMessageRepository messageRepository,
            DeliveryChatPort deliveryChatPort,
            IdentityFacade identityFacade,
            SimpMessagingTemplate messagingTemplate
    ) {
        this(messageRepository, deliveryChatPort, identityFacade, messagingTemplate, Clock.systemUTC());
    }

    public OrderChatService(
            OrderChatMessageRepository messageRepository,
            DeliveryChatPort deliveryChatPort,
            IdentityFacade identityFacade,
            SimpMessagingTemplate messagingTemplate,
            Clock clock
    ) {
        this.messageRepository = messageRepository;
        this.deliveryChatPort = deliveryChatPort;
        this.identityFacade = identityFacade;
        this.messagingTemplate = messagingTemplate;
        this.clock = clock;
    }

    public OrderChatThreadResponse getThread(UUID orderId, AuthenticatedUser actor) {
        DeliveryChatOrderView order = deliveryChatPort.findOrderForChat(orderId)
                .orElseThrow(() -> DomainException.notFound("Delivery order not found"));
        return buildThread(order, actor);
    }

    public OrderChatThreadResponse getThreadByTrackingCode(String trackingCode, AuthenticatedUser actor) {
        DeliveryChatOrderView order = deliveryChatPort.findOrderForChatByTrackingCode(trackingCode)
                .orElseThrow(() -> DomainException.notFound("Delivery order not found"));
        return buildThread(order, actor);
    }

    @Transactional
    public OrderChatMessageResponse sendMessage(
            UUID orderId,
            AuthenticatedUser actor,
            SendOrderChatMessageRequest request
    ) {
        DeliveryChatOrderView order = deliveryChatPort.findOrderForChat(orderId)
                .orElseThrow(() -> DomainException.notFound("Delivery order not found"));

        ChatParticipantRole participantRole = resolveParticipantRole(order, actor.userId(), actor.role());
        if (!isChatWritable(order.status())) {
            throw DomainException.conflict("Chat is closed for completed or cancelled deliveries");
        }

        String trimmedBody = request.body() == null ? "" : request.body().trim();
        if (trimmedBody.isEmpty()) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Message body cannot be blank");
        }
        if (trimmedBody.length() > 1000) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Message body must be 1000 characters or fewer");
        }

        UserSummary sender = identityFacade.requireActiveUser(actor.userId());
        String senderName = sender.fullName() != null && !sender.fullName().isBlank()
                ? sender.fullName().trim()
                : participantRole == ChatParticipantRole.ADMIN ? "DIGIYAC Support" : "DIGIYAC User";

        OrderChatMessageEntity saved = messageRepository.save(new OrderChatMessageEntity(
                order.orderId(),
                actor.userId(),
                senderName,
                participantRole,
                trimmedBody,
                clock.instant()
        ));

        OrderChatMessageResponse dto = OrderChatMessageResponse.from(saved, order.trackingCode());
        broadcastMessage(order, dto);
        return dto;
    }

    @Override
    public boolean canAccessOrderChat(UUID userId, UserRole role, UUID orderId) {
        if (userId == null || role == null || orderId == null) {
            return false;
        }
        return deliveryChatPort.findOrderForChat(orderId)
                .map(order -> isAuthorized(order, userId, role))
                .orElse(false);
    }

    private OrderChatThreadResponse buildThread(DeliveryChatOrderView order, AuthenticatedUser actor) {
        ensureAuthorized(order, actor.userId(), actor.role());
        List<OrderChatMessageResponse> messages = messageRepository
                .findByOrderIdOrderByCreatedAtAscIdAsc(order.orderId())
                .stream()
                .map(entity -> OrderChatMessageResponse.from(entity, order.trackingCode()))
                .toList();
        return new OrderChatThreadResponse(
                order.orderId(),
                order.trackingCode(),
                order.status(),
                isChatWritable(order.status()),
                messages
        );
    }

    private void broadcastMessage(DeliveryChatOrderView order, OrderChatMessageResponse dto) {
        if (messagingTemplate == null) {
            return;
        }
        messagingTemplate.convertAndSend("/topic/orders/" + order.orderId() + "/chat", dto);
        messagingTemplate.convertAndSendToUser(order.requesterId().toString(), "/queue/chat", dto);
        if (order.runnerId() != null && !order.runnerId().equals(order.requesterId())) {
            messagingTemplate.convertAndSendToUser(order.runnerId().toString(), "/queue/chat", dto);
        }
    }

    static boolean isChatWritable(OrderStatus status) {
        return status != OrderStatus.DELIVERED
                && status != OrderStatus.CANCELLED
                && status != OrderStatus.REFUNDED;
    }

    private static boolean isAuthorized(DeliveryChatOrderView order, UUID userId, UserRole role) {
        if (role == UserRole.ADMIN || role == UserRole.SUPER_ADMIN) {
            return true;
        }
        return userId.equals(order.requesterId()) || userId.equals(order.runnerId());
    }

    private static void ensureAuthorized(DeliveryChatOrderView order, UUID userId, UserRole role) {
        if (!isAuthorized(order, userId, role)) {
            throw DomainException.forbidden("You do not have access to this delivery chat");
        }
    }

    private static ChatParticipantRole resolveParticipantRole(
            DeliveryChatOrderView order,
            UUID userId,
            UserRole role
    ) {
        ensureAuthorized(order, userId, role);
        if (userId.equals(order.requesterId())) {
            return ChatParticipantRole.REQUESTER;
        }
        if (userId.equals(order.runnerId())) {
            return ChatParticipantRole.COURIER;
        }
        return ChatParticipantRole.ADMIN;
    }
}
