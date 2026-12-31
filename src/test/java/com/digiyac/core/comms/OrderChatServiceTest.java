package com.digiyac.core.comms;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.comms.dto.OrderChatMessageResponse;
import com.digiyac.core.comms.dto.OrderChatThreadResponse;
import com.digiyac.core.comms.dto.SendOrderChatMessageRequest;
import com.digiyac.core.comms.entity.OrderChatMessageEntity;
import com.digiyac.core.comms.event.OrderChatMessageSentEvent;
import com.digiyac.core.comms.repository.OrderChatMessageRepository;
import com.digiyac.core.comms.service.OrderChatBroadcastListener;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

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
    private List<OrderChatMessageSentEvent> publishedEvents;
    private Map<String, Object> topicBroadcasts;
    private Map<String, Object> userBroadcasts;
    private AtomicReference<Instant> currentInstant;
    private OrderChatBroadcastListener broadcastListener;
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
        publishedEvents = new ArrayList<>();
        topicBroadcasts = new HashMap<>();
        userBroadcasts = new HashMap<>();
        currentInstant = new AtomicReference<>(Instant.parse("2026-12-26T14:00:00Z"));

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
                        case "findTop200ByOrderIdOrderByCreatedAtDescIdDesc" -> {
                            UUID targetId = (UUID) args[0];
                            return storedMessages.stream()
                                    .filter(m -> m.getOrderId().equals(targetId))
                                    .sorted(Comparator.comparing(OrderChatMessageEntity::getCreatedAt)
                                            .thenComparing(OrderChatMessageEntity::getId)
                                            .reversed())
                                    .limit(200)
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
                adminId, new UserSummary(adminId, null, "Lead Admin", "+233240000003", "admin@digiyac.com", UserRole.SUPER_ADMIN, AccountTier.STANDARD, false),
                outsiderId, new UserSummary(outsiderId, campusId, "Outsider User", "+233240000099", "outsider@ttu.edu.gh", UserRole.CUSTOMER, AccountTier.STANDARD, false)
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
        broadcastListener = new OrderChatBroadcastListener(messagingTemplate);

        ApplicationEventPublisher eventPublisher = event -> {
            if (event instanceof OrderChatMessageSentEvent chatEvent) {
                publishedEvents.add(chatEvent);
            }
        };

        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        service = new OrderChatService(repo, deliveryChatPort, identityFacade, eventPublisher, mutableClock);
    }

    @Test
    void requesterCourierAndAdminCanSendAndReadAndAfterCommitListenerBroadcasts() throws NoSuchMethodException {
        AuthenticatedUser requester = new AuthenticatedUser(requesterId, UserRole.CUSTOMER, null, "+233240000001");
        AuthenticatedUser courier = new AuthenticatedUser(runnerId, UserRole.RUNNER, null, "+233240000002");
        AuthenticatedUser admin = new AuthenticatedUser(adminId, UserRole.SUPER_ADMIN, null, "+233240000003");

        OrderChatMessageResponse m1 = service.sendMessage(orderId, requester, new SendOrderChatMessageRequest("  I am at Ahanta Hall gate. "));
        assertThat(m1.senderRole()).isEqualTo(ChatParticipantRole.REQUESTER);
        assertThat(m1.senderName()).isEqualTo("Ama Mensah");
        assertThat(m1.body()).isEqualTo("I am at Ahanta Hall gate.");
        assertThat(publishedEvents).hasSize(1);
        assertThat(topicBroadcasts).isEmpty();

        // Listener broadcasts only when Spring fires it AFTER_COMMIT
        Method listenerMethod = OrderChatBroadcastListener.class
                .getMethod("onOrderChatMessageSent", OrderChatMessageSentEvent.class);
        TransactionalEventListener annotation = listenerMethod.getAnnotation(TransactionalEventListener.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);

        broadcastListener.onOrderChatMessageSent(publishedEvents.getFirst());
        assertThat(topicBroadcasts).containsKey("/topic/orders/" + orderId + "/chat");
        assertThat(userBroadcasts).containsKeys(
                requesterId + ":/queue/chat",
                runnerId + ":/queue/chat"
        );

        currentInstant.set(currentInstant.get().plusSeconds(1));
        OrderChatMessageResponse m2 = service.sendMessage(orderId, courier, new SendOrderChatMessageRequest("Two minutes away!\nCheck gate."));
        assertThat(m2.senderRole()).isEqualTo(ChatParticipantRole.COURIER);

        currentInstant.set(currentInstant.get().plusSeconds(1));
        OrderChatMessageResponse m3 = service.sendMessage(orderId, admin, new SendOrderChatMessageRequest("Support checking in."));
        assertThat(m3.senderRole()).isEqualTo(ChatParticipantRole.ADMIN);

        OrderChatThreadResponse thread = service.getThreadByTrackingCode("dgy-998877", requester);
        assertThat(thread.canSend()).isTrue();
        assertThat(thread.messages()).hasSize(3);
        assertThat(thread.messages().get(0).body()).isEqualTo("I am at Ahanta Hall gate.");
        assertThat(thread.messages().get(2).body()).isEqualTo("Support checking in.");
    }

    @Test
    void rejectsNullRequestBlankAndNullByteControlCharsWith400() {
        AuthenticatedUser requester = new AuthenticatedUser(requesterId, UserRole.CUSTOMER, null, "+233240000001");

        assertThatThrownBy(() -> service.sendMessage(orderId, requester, null))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> service.sendMessage(orderId, requester, new SendOrderChatMessageRequest("   \u2003  ")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> service.sendMessage(orderId, requester, new SendOrderChatMessageRequest("hello\u0000world")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST))
                .hasMessageContaining("unsupported characters");

        assertThatThrownBy(() -> service.sendMessage(orderId, requester, new SendOrderChatMessageRequest("bad\uD800surrogate")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST))
                .hasMessageContaining("unsupported characters");

        assertThat(storedMessages).isEmpty();
        assertThat(publishedEvents).isEmpty();

        // Valid surrogate pair (emoji) is accepted
        OrderChatMessageResponse emojiMsg = service.sendMessage(
                orderId, requester, new SendOrderChatMessageRequest("Package ready \uD83D\uDCE6"));
        assertThat(emojiMsg.body()).isEqualTo("Package ready \uD83D\uDCE6");
    }

    @Test
    void capsHistoryToLatest200MessagesInChronologicalOrder() {
        Instant base = Instant.parse("2026-12-26T10:00:00Z");
        for (int i = 1; i <= 250; i++) {
            OrderChatMessageEntity msg = new OrderChatMessageEntity(
                    orderId, requesterId, "Ama Mensah", ChatParticipantRole.REQUESTER,
                    "msg-" + i, base.plusSeconds(i));
            msg.setIdForTest(UUID.randomUUID());
            storedMessages.add(msg);
        }

        AuthenticatedUser requester = new AuthenticatedUser(requesterId, UserRole.CUSTOMER, null, "+233240000001");
        OrderChatThreadResponse thread = service.getThread(orderId, requester);
        assertThat(thread.messages()).hasSize(200);
        assertThat(thread.messages().getFirst().body()).isEqualTo("msg-51");
        assertThat(thread.messages().getLast().body()).isEqualTo("msg-250");
    }

    @Test
    void enforcesPerUserRateLimitAcrossSendsAndResetsAfterWindow() {
        AuthenticatedUser requester = new AuthenticatedUser(requesterId, UserRole.CUSTOMER, null, "+233240000001");

        for (int i = 1; i <= 20; i++) {
            service.sendMessage(orderId, requester, new SendOrderChatMessageRequest("ping " + i));
        }

        assertThatThrownBy(() -> service.sendMessage(orderId, requester, new SendOrderChatMessageRequest("ping 21")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        currentInstant.set(currentInstant.get().plusSeconds(61));
        OrderChatMessageResponse afterReset = service.sendMessage(
                orderId, requester, new SendOrderChatMessageRequest("ping after cooldown"));
        assertThat(afterReset.body()).isEqualTo("ping after cooldown");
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
