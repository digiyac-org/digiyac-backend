package com.digiyac.core.comms;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.comms.dto.OrderChatMessageResponse;
import com.digiyac.core.comms.dto.OrderChatThreadResponse;
import com.digiyac.core.comms.dto.SendOrderChatMessageRequest;
import com.digiyac.core.comms.entity.OrderChatMessageEntity;
import com.digiyac.core.comms.repository.OrderChatMessageRepository;
import com.digiyac.core.comms.service.OrderChatService;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.port.DeliveryChatOrderView;
import com.digiyac.core.delivery.port.DeliveryChatPort;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderChatServiceTest {

    private UUID orderId;
    private UUID requesterId;
    private UUID runnerId;
    private UUID adminId;
    private UUID outsiderId;
    private DeliveryChatOrderView currentOrder;
    private List<OrderChatMessageEntity> storedMessages;
    private Map<String, Object> topicBroadcasts;
    private Map<String, Object> userBroadcasts;
    private OrderChatService service;

    @BeforeEach
    void setUp() {
        orderId = UUID.randomUUID();
        requesterId = UUID.randomUUID();
        runnerId = UUID.randomUUID();
        adminId = UUID.randomUUID();
        outsiderId = UUID.randomUUID();
        UUID campusId = UUID.randomUUID();

        currentOrder = new DeliveryChatOrderView(
                orderId, "DGY-998877", requesterId, runnerId, OrderStatus.IN_TRANSIT);
        storedMessages = new ArrayList<>();
        topicBroadcasts = new HashMap<>();
        userBroadcasts = new HashMap<>();

        OrderChatMessageRepository repo = (OrderChatMessageRepository) Proxy.newProxyInstance(
                OrderChatMessageRepository.class.getClassLoader(),
                new Class<?>[]{OrderChatMessageRepository.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "save" -> {
                            OrderChatMessageEntity entity = (OrderChatMessageEntity) args[0];
                            if (entity.getId() == null) {
                                entity.setIdForTest(UUID.randomUUID());
                            }
                            storedMessages.add(entity);
                            return entity;
                        }
                        case "findByOrderIdOrderByCreatedAtAscIdAsc" -> {
                            UUID targetId = (UUID) args[0];
                            return storedMessages.stream()
                                    .filter(m -> m.getOrderId().equals(targetId))
                                    .sorted(Comparator.comparing(OrderChatMessageEntity::getCreatedAt)
                                            .thenComparing(OrderChatMessageEntity::getId))
                                    .toList();
                        }
                        default -> throw new UnsupportedOperationException("Unexpected repo method: " + method.getName());
                    }
                }
        );

        DeliveryChatPort deliveryChatPort = new DeliveryChatPort() {
            @Override
            public Optional<DeliveryChatOrderView> findOrderForChat(UUID id) {
                return currentOrder != null && currentOrder.orderId().equals(id)
                        ? Optional.of(currentOrder)
                        : Optional.empty();
            }

            @Override
            public Optional<DeliveryChatOrderView> findOrderForChatByTrackingCode(String trackingCode) {
                return currentOrder != null && currentOrder.trackingCode().equalsIgnoreCase(trackingCode.trim())
                        ? Optional.of(currentOrder)
                        : Optional.empty();
            }
        };

        Map<UUID, UserSummary> users = Map.of(
                requesterId, new UserSummary(requesterId, campusId, "Ama Mensah", "+233240000001", "ama@ttu.edu.gh", UserRole.CUSTOMER, AccountTier.STANDARD, false),
                runnerId, new UserSummary(runnerId, campusId, "Kofi Boateng", "+233240000002", "kofi@ttu.edu.gh", UserRole.RUNNER, AccountTier.STANDARD, false),
                adminId, new UserSummary(adminId, null, "Lead Admin", "+233240000003", "admin@digiyac.com", UserRole.SUPER_ADMIN, AccountTier.STANDARD, false)
        );

        IdentityFacade identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID userId) {
                UserSummary summary = users.get(userId);
                if (summary == null) throw DomainException.notFound("User not found");
                return summary;
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID id, UUID uniId) {
                throw new UnsupportedOperationException();
            }
        };

        MessageChannel noOpChannel = (message, timeout) -> true;
        SimpMessagingTemplate messagingTemplate = new SimpMessagingTemplate(noOpChannel) {
            @Override
            public void convertAndSend(String destination, Object payload) {
                topicBroadcasts.put(destination, payload);
            }

            @Override
            public void convertAndSendToUser(String user, String destination, Object payload) {
                userBroadcasts.put(user + ":" + destination, payload);
            }
        };

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-26T14:00:00Z"), ZoneOffset.UTC);
        service = new OrderChatService(repo, deliveryChatPort, identityFacade, messagingTemplate, fixedClock);
    }

    @Test
    void requesterCourierAndAdminCanSendAndReadAndBroadcastToTopicAndUserQueues() {
        AuthenticatedUser requester = new AuthenticatedUser(requesterId, UserRole.CUSTOMER, null, "+233240000001");
        AuthenticatedUser courier = new AuthenticatedUser(runnerId, UserRole.RUNNER, null, "+233240000002");
        AuthenticatedUser admin = new AuthenticatedUser(adminId, UserRole.SUPER_ADMIN, null, "+233240000003");

        OrderChatMessageResponse m1 = service.sendMessage(orderId, requester, new SendOrderChatMessageRequest("  I am at Ahanta Hall gate. "));
        assertThat(m1.senderRole()).isEqualTo(ChatParticipantRole.REQUESTER);
        assertThat(m1.senderName()).isEqualTo("Ama Mensah");
        assertThat(m1.body()).isEqualTo("I am at Ahanta Hall gate.");
        assertThat(topicBroadcasts).containsKey("/topic/orders/" + orderId + "/chat");
        assertThat(userBroadcasts).containsKeys(
                requesterId + ":/queue/chat",
                runnerId + ":/queue/chat"
        );

        OrderChatMessageResponse m2 = service.sendMessage(orderId, courier, new SendOrderChatMessageRequest("Two minutes away!"));
        assertThat(m2.senderRole()).isEqualTo(ChatParticipantRole.COURIER);

        OrderChatMessageResponse m3 = service.sendMessage(orderId, admin, new SendOrderChatMessageRequest("Support checking in."));
        assertThat(m3.senderRole()).isEqualTo(ChatParticipantRole.ADMIN);

        OrderChatThreadResponse thread = service.getThreadByTrackingCode("dgy-998877", requester);
        assertThat(thread.canSend()).isTrue();
        assertThat(thread.messages()).hasSize(3);
    }

    @Test
    void rejectsUnauthorizedOutsiderWith403() {
        AuthenticatedUser outsider = new AuthenticatedUser(outsiderId, UserRole.CUSTOMER, null, "+233240000099");

        assertThatThrownBy(() -> service.getThread(orderId, outsider))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> service.sendMessage(orderId, outsider, new SendOrderChatMessageRequest("Hello")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(service.canAccessOrderChat(outsiderId, UserRole.CUSTOMER, orderId)).isFalse();
        assertThat(service.canAccessOrderChat(adminId, UserRole.SUPER_ADMIN, orderId)).isTrue();
    }

    @Test
    void rejectsSendingOnDeliveredOrCancelledOrderWith409WhileAllowingRead() {
        currentOrder = new DeliveryChatOrderView(
                orderId, "DGY-998877", requesterId, runnerId, OrderStatus.DELIVERED);
        AuthenticatedUser requester = new AuthenticatedUser(requesterId, UserRole.CUSTOMER, null, "+233240000001");

        OrderChatThreadResponse thread = service.getThread(orderId, requester);
        assertThat(thread.canSend()).isFalse();

        assertThatThrownBy(() -> service.sendMessage(orderId, requester, new SendOrderChatMessageRequest("After delivery")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }
}
