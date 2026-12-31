package com.digiyac.core.comms.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.comms.ChatParticipantRole;
import com.digiyac.core.comms.dto.OrderChatMessageResponse;
import com.digiyac.core.comms.dto.OrderChatThreadResponse;
import com.digiyac.core.comms.dto.SendOrderChatMessageRequest;
import com.digiyac.core.comms.entity.OrderChatMessageEntity;
import com.digiyac.core.comms.event.OrderChatMessageSentEvent;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
@Transactional(readOnly = true)
public class OrderChatService implements OrderChatSubscriptionAuthorizer {

    static final int MAX_SENDER_NAME_LENGTH = 140;
    static final int MAX_MESSAGES_PER_MINUTE = 20;
    private static final long RATE_LIMIT_WINDOW_MILLIS = 60_000L;
    private static final int MAX_TRACKED_SENDERS = 10_000;

    private final OrderChatMessageRepository messageRepository;
    private final DeliveryChatPort deliveryChatPort;
    private final IdentityFacade identityFacade;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, Deque<Long>> sendRateBuckets = new ConcurrentHashMap<>();

    @Autowired
    public OrderChatService(
            OrderChatMessageRepository messageRepository,
            DeliveryChatPort deliveryChatPort,
            IdentityFacade identityFacade,
            ApplicationEventPublisher eventPublisher
    ) {
        this(messageRepository, deliveryChatPort, identityFacade, eventPublisher, Clock.systemUTC());
    }

    public OrderChatService(
            OrderChatMessageRepository messageRepository,
            DeliveryChatPort deliveryChatPort,
            IdentityFacade identityFacade,
            ApplicationEventPublisher eventPublisher,
            Clock clock
    ) {
        this.messageRepository = messageRepository;
        this.deliveryChatPort = deliveryChatPort;
        this.identityFacade = identityFacade;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    public OrderChatThreadResponse getThread(UUID orderId, AuthenticatedUser actor) {
        requireActor(actor);
        DeliveryChatOrderView order = deliveryChatPort.findOrderForChat(orderId)
                .orElseThrow(() -> DomainException.notFound("Delivery order not found"));
        return buildThread(order, actor);
    }

    public OrderChatThreadResponse getThreadByTrackingCode(String trackingCode, AuthenticatedUser actor) {
        requireActor(actor);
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
        requireActor(actor);
        UserSummary sender = identityFacade.requireActiveUser(actor.userId());
        return sendMessageFromActiveUser(orderId, sender, request);
    }

    @Transactional
    public OrderChatMessageResponse sendMessageFromActiveUser(
            UUID orderId,
            UserSummary sender,
            SendOrderChatMessageRequest request
    ) {
        if (sender == null || sender.id() == null || sender.role() == null) {
            throw DomainException.unauthorized("Authentication required");
        }
        if (sender.suspended()) {
            throw DomainException.forbidden("User account is suspended");
        }

        DeliveryChatOrderView order = deliveryChatPort.findOrderForChat(orderId)
                .orElseThrow(() -> DomainException.notFound("Delivery order not found"));

        ChatParticipantRole participantRole = resolveParticipantRole(order, sender.id(), sender.role());
        if (!isChatWritable(order.status())) {
            throw DomainException.conflict("Chat is closed for completed or cancelled deliveries");
        }

        enforceSendRateLimit(sender.id());

        if (request == null || request.body() == null) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Message body cannot be blank");
        }
        String rawBody = request.body();
        if (containsDisallowedChars(rawBody)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Message body contains unsupported characters");
        }

        String trimmedBody = rawBody.strip();
        if (trimmedBody.isEmpty()) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Message body cannot be blank");
        }
        if (trimmedBody.length() > 1000) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Message body must be 1000 characters or fewer");
        }

        String senderName = sanitizeSenderName(sender.fullName(), participantRole);

        OrderChatMessageEntity saved = messageRepository.save(new OrderChatMessageEntity(
                order.orderId(),
                sender.id(),
                senderName,
                participantRole,
                trimmedBody,
                clock.instant()
        ));

        OrderChatMessageResponse dto = OrderChatMessageResponse.from(saved, order.trackingCode());
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new OrderChatMessageSentEvent(
                    order.orderId(),
                    order.requesterId(),
                    order.runnerId(),
                    dto
            ));
        }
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
        List<OrderChatMessageEntity> newestFirst = new ArrayList<>(
                messageRepository.findTop200ByOrderIdOrderByCreatedAtDescIdDesc(order.orderId())
        );
        Collections.reverse(newestFirst);
        List<OrderChatMessageResponse> messages = newestFirst.stream()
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

    private void enforceSendRateLimit(UUID senderId) {
        long now = clock.millis();
        long cutoff = now - RATE_LIMIT_WINDOW_MILLIS;

        if (sendRateBuckets.size() >= MAX_TRACKED_SENDERS && !sendRateBuckets.containsKey(senderId)) {
            evictStaleBuckets(cutoff);
            if (sendRateBuckets.size() >= MAX_TRACKED_SENDERS) {
                throw new DomainException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too many chat messages; please try again shortly"
                );
            }
        }

        AtomicBoolean allowed = new AtomicBoolean(false);
        sendRateBuckets.compute(senderId, (key, existing) -> {
            Deque<Long> timestamps = existing != null ? existing : new ArrayDeque<>();
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() < MAX_MESSAGES_PER_MINUTE) {
                timestamps.addLast(now);
                allowed.set(true);
            }
            return timestamps.isEmpty() ? null : timestamps;
        });

        if (!allowed.get()) {
            throw new DomainException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Too many chat messages; please try again shortly"
            );
        }
    }

    private void evictStaleBuckets(long cutoff) {
        for (UUID key : sendRateBuckets.keySet()) {
            sendRateBuckets.computeIfPresent(key, (k, deque) -> {
                while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                    deque.pollFirst();
                }
                return deque.isEmpty() ? null : deque;
            });
        }
    }

    private static boolean containsDisallowedChars(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\0' || ch == 0x7F || (ch < 0x20 && ch != '\n' && ch != '\r' && ch != '\t')) {
                return true;
            }
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    return true;
                }
                i++;
            } else if (Character.isLowSurrogate(ch)) {
                return true;
            }
        }
        return false;
    }

    private static String sanitizeSenderName(String rawName, ChatParticipantRole role) {
        String fallback = role == ChatParticipantRole.ADMIN ? "DIGIYAC Support" : "DIGIYAC User";
        if (rawName == null || rawName.isBlank()) {
            return fallback;
        }
        StringBuilder cleaned = new StringBuilder(rawName.length());
        for (int i = 0; i < rawName.length(); i++) {
            char ch = rawName.charAt(i);
            if (ch == '\0' || ch == 0x7F || ch < 0x20) {
                continue;
            }
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 < rawName.length() && Character.isLowSurrogate(rawName.charAt(i + 1))) {
                    cleaned.append(ch).append(rawName.charAt(i + 1));
                    i++;
                }
                continue;
            }
            if (Character.isLowSurrogate(ch)) {
                continue;
            }
            cleaned.append(ch);
        }
        String stripped = cleaned.toString().strip();
        if (stripped.isEmpty()) {
            return fallback;
        }
        if (stripped.length() <= MAX_SENDER_NAME_LENGTH) {
            return stripped;
        }
        int end = MAX_SENDER_NAME_LENGTH;
        if (Character.isHighSurrogate(stripped.charAt(end - 1))) {
            end--;
        }
        return stripped.substring(0, end);
    }

    private static void requireActor(AuthenticatedUser actor) {
        if (actor == null || actor.userId() == null || actor.role() == null) {
            throw DomainException.unauthorized("Authentication required");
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
