package com.digiyac.core.dispatch.config;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.security.JwtTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.security.Principal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebSocketConfigTest {

    private static final MessageChannel NO_OP_CHANNEL = (message, timeout) -> true;

    private UUID activeUserId;
    private UUID authorizedOrderId;
    private UUID unauthorizedOrderId;
    private UUID campusId;
    private AtomicBoolean suspended;
    private ChannelInterceptor interceptor;

    @BeforeEach
    void setUp() {
        activeUserId = UUID.randomUUID();
        authorizedOrderId = UUID.randomUUID();
        unauthorizedOrderId = UUID.randomUUID();
        campusId = UUID.randomUUID();
        suspended = new AtomicBoolean(false);

        JwtTokenService jwtTokenService = new JwtTokenService(
                "super-secret-test-signing-key-32-bytes-minimum", 3600L, new ObjectMapper());
        IdentityFacade identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID userId) {
                if (suspended.get()) {
                    throw DomainException.forbidden("User account is suspended");
                }
                return new UserSummary(
                        userId, campusId, "Runner One", "+233240000001",
                        "runner@example.com", UserRole.RUNNER, AccountTier.STANDARD, false);
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId) {
                throw new UnsupportedOperationException();
            }
        };

        OrderChatSubscriptionAuthorizer chatAuthorizer = (userId, role, orderId) ->
                userId.equals(activeUserId) && orderId.equals(authorizedOrderId);

        WebSocketConfig config = new WebSocketConfig(
                jwtTokenService, identityFacade, List.of("http://localhost:3000"), chatAuthorizer);
        interceptor = config.createInboundChannelInterceptor();
    }

    @Test
    void rejectsDirectBrokerAndCrossUserOfferSendTargetsWith403() {
        Principal principal = new UsernamePasswordAuthenticationToken(activeUserId.toString(), null, List.of());

        for (String target : List.of(
                "/user/11111111-1111-1111-1111-111111111111/queue/offers",
                "/topic/orders",
                "/queue/offers"
        )) {
            Message<?> msg = buildFrame(StompCommand.SEND, target, principal);
            assertThatThrownBy(() -> interceptor.preSend(msg, NO_OP_CHANNEL))
                    .isInstanceOf(DomainException.class)
                    .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN))
                    .hasMessageContaining("Direct broker SEND is not allowed");
        }

        Message<?> appMsg = buildFrame(StompCommand.SEND, "/app/offers/ack", principal);
        assertThat(interceptor.preSend(appMsg, NO_OP_CHANNEL)).isSameAs(appMsg);
    }

    @Test
    void rejectsUnauthenticatedSendAndSubscribeWith401() {
        Message<?> sendMsg = buildFrame(StompCommand.SEND, "/app/offers/ack", null);
        assertThatThrownBy(() -> interceptor.preSend(sendMsg, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        Message<?> subscribeMsg = buildFrame(StompCommand.SUBSCRIBE, "/user/queue/offers", null);
        assertThatThrownBy(() -> interceptor.preSend(subscribeMsg, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void allowsActiveUserSubscribeToOwnOffersQueueAndBlocksSuspendedOrOtherDestinations() {
        Principal principal = new UsernamePasswordAuthenticationToken(activeUserId.toString(), null, List.of());

        Message<?> allowed = buildFrame(StompCommand.SUBSCRIBE, "/user/queue/offers", principal);
        assertThat(interceptor.preSend(allowed, NO_OP_CHANNEL)).isSameAs(allowed);

        Message<?> allowedChatQueue = buildFrame(StompCommand.SUBSCRIBE, "/user/queue/chat", principal);
        assertThat(interceptor.preSend(allowedChatQueue, NO_OP_CHANNEL)).isSameAs(allowedChatQueue);

        Message<?> allowedOrderTopic = buildFrame(
                StompCommand.SUBSCRIBE, "/topic/orders/" + authorizedOrderId + "/chat", principal);
        assertThat(interceptor.preSend(allowedOrderTopic, NO_OP_CHANNEL)).isSameAs(allowedOrderTopic);

        Message<?> forbiddenOrderTopic = buildFrame(
                StompCommand.SUBSCRIBE, "/topic/orders/" + unauthorizedOrderId + "/chat", principal);
        assertThatThrownBy(() -> interceptor.preSend(forbiddenOrderTopic, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        Message<?> otherQueue = buildFrame(StompCommand.SUBSCRIBE, "/topic/orders", principal);
        assertThatThrownBy(() -> interceptor.preSend(otherQueue, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        suspended.set(true);
        Message<?> suspendedSubscribe = buildFrame(StompCommand.SUBSCRIBE, "/user/queue/offers", principal);
        assertThatThrownBy(() -> interceptor.preSend(suspendedSubscribe, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN))
                .hasMessageContaining("suspended");
    }

    private static Message<byte[]> buildFrame(StompCommand command, String destination, Principal user) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination(destination);
        accessor.setUser(user);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
