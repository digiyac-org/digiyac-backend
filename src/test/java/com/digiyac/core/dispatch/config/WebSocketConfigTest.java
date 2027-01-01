package com.digiyac.core.dispatch.config;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.security.TokenRevocationPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebSocketConfigTest {

    private static final MessageChannel NO_OP_CHANNEL = (message, timeout) -> true;

    private UUID activeUserId;
    private UUID authorizedOrderId;
    private UUID unauthorizedOrderId;
    private UUID campusId;
    private AtomicBoolean suspended;
    private AtomicBoolean tokenRevoked;
    private AtomicLong activeTokenVersion;
    private AtomicInteger requireActiveUserCalls;
    private AtomicReference<Instant> currentInstant;
    private JwtTokenService jwtTokenService;
    private ChannelInterceptor interceptor;

    @BeforeEach
    void setUp() {
        activeUserId = UUID.randomUUID();
        authorizedOrderId = UUID.randomUUID();
        unauthorizedOrderId = UUID.randomUUID();
        campusId = UUID.randomUUID();
        suspended = new AtomicBoolean(false);
        tokenRevoked = new AtomicBoolean(false);
        activeTokenVersion = new AtomicLong(0L);
        requireActiveUserCalls = new AtomicInteger(0);
        currentInstant = new AtomicReference<>(Instant.parse("2026-12-26T12:00:00Z"));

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

        jwtTokenService = new JwtTokenService(
                "super-secret-test-signing-key-32-bytes-minimum", 900L, new ObjectMapper(), mutableClock);
        IdentityFacade identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID userId) {
                requireActiveUserCalls.incrementAndGet();
                if (suspended.get()) {
                    throw DomainException.forbidden("User account is suspended");
                }
                return new UserSummary(
                        userId, campusId, "Runner One", "+233240000001",
                        "runner@example.com", UserRole.RUNNER, AccountTier.STANDARD, false);
            }

            @Override
            public UserSummary requireActiveUserForSession(UUID userId, long tokenVersion) {
                if (tokenVersion != activeTokenVersion.get()) {
                    throw DomainException.unauthorized("Session has been revoked");
                }
                return requireActiveUser(userId);
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId) {
                throw new UnsupportedOperationException();
            }
        };

        OrderChatSubscriptionAuthorizer chatAuthorizer = (userId, role, orderId) ->
                userId.equals(activeUserId) && orderId.equals(authorizedOrderId);

        TokenRevocationPort revocationPort = new TokenRevocationPort() {
            @Override
            public void revokeAccessToken(String jti, Instant expiresAt) {
                tokenRevoked.set(true);
            }

            @Override
            public boolean isJtiRevoked(String jti) {
                return tokenRevoked.get();
            }
        };

        WebSocketConfig config = new WebSocketConfig(
                jwtTokenService, identityFacade, List.of("http://localhost:3000"), chatAuthorizer, revocationPort, mutableClock);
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

        suspended.set(true);
        Message<?> suspendedSend = buildFrame(StompCommand.SEND, "/app/orders/" + authorizedOrderId + "/chat", principal);
        assertThatThrownBy(() -> interceptor.preSend(suspendedSend, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN))
                .hasMessageContaining("suspended");
    }

    @Test
    void enforcesStompSendRateLimitBeforeDbLookupAndResetsAfterWindow() {
        Principal principal = new UsernamePasswordAuthenticationToken(activeUserId.toString(), null, List.of());

        for (int i = 0; i < WebSocketConfig.STOMP_SEND_LIMIT_PER_MINUTE; i++) {
            Message<?> msg = buildFrame(StompCommand.SEND, "/app/orders/" + authorizedOrderId + "/chat", principal);
            assertThat(interceptor.preSend(msg, NO_OP_CHANNEL)).isSameAs(msg);
        }
        int callsBeforeThrottle = requireActiveUserCalls.get();

        Message<?> throttled = buildFrame(StompCommand.SEND, "/app/orders/" + authorizedOrderId + "/chat", principal);
        assertThatThrownBy(() -> interceptor.preSend(throttled, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        // Rate limit ran before requireActiveUser, preventing DB amplification
        assertThat(requireActiveUserCalls.get()).isEqualTo(callsBeforeThrottle);

        currentInstant.set(currentInstant.get().plusSeconds(61));
        Message<?> afterCooldown = buildFrame(StompCommand.SEND, "/app/orders/" + authorizedOrderId + "/chat", principal);
        assertThat(interceptor.preSend(afterCooldown, NO_OP_CHANNEL)).isSameAs(afterCooldown);
    }

    @Test
    void authenticatesStomp12StompConnectFrame() {
        String jwt = jwtTokenService.issueToken(
                new AuthenticatedUser(activeUserId, UserRole.RUNNER, campusId, "+233240000001"));
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.STOMP);
        accessor.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
        accessor.setLeaveMutable(true);
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        interceptor.preSend(frame, NO_OP_CHANNEL);
        assertThat(accessor.getUser()).isNotNull();
        assertThat(accessor.getUser().getName()).isEqualTo(activeUserId.toString());

        // Revoking the session jti immediately cuts off subsequent SEND frames on the open session
        tokenRevoked.set(true);
        Message<?> sendAfterLogout = buildFrame(
                StompCommand.SEND, "/app/orders/" + authorizedOrderId + "/chat", accessor.getUser());
        assertThatThrownBy(() -> interceptor.preSend(sendAfterLogout, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED))
                .hasMessageContaining("revoked");

        // Even if Redis evicts the jti after token TTL expires (15m+), the socket stays dead (no zombie revival)
        tokenRevoked.set(false);
        currentInstant.set(currentInstant.get().plusSeconds(901));
        Message<?> sendAfterExpiry = buildFrame(
                StompCommand.SEND, "/app/orders/" + authorizedOrderId + "/chat", accessor.getUser());
        assertThatThrownBy(() -> interceptor.preSend(sendAfterExpiry, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED))
                .hasMessageContaining("expired");

        // Rewind clock inside TTL and bump tokenVersion (logout-all / password reset) -> rejected with 401
        currentInstant.set(currentInstant.get().minusSeconds(600));
        activeTokenVersion.set(1L);
        Message<?> sendAfterVersionBump = buildFrame(
                StompCommand.SEND, "/app/orders/" + authorizedOrderId + "/chat", accessor.getUser());
        assertThatThrownBy(() -> interceptor.preSend(sendAfterVersionBump, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED))
                .hasMessageContaining("revoked");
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

        Message<?> allowedTrackingQueue = buildFrame(StompCommand.SUBSCRIBE, "/user/queue/tracking", principal);
        assertThat(interceptor.preSend(allowedTrackingQueue, NO_OP_CHANNEL)).isSameAs(allowedTrackingQueue);

        Message<?> allowedErrorQueue = buildFrame(StompCommand.SUBSCRIBE, "/user/queue/errors", principal);
        assertThat(interceptor.preSend(allowedErrorQueue, NO_OP_CHANNEL)).isSameAs(allowedErrorQueue);

        Message<?> allowedOrderTopic = buildFrame(
                StompCommand.SUBSCRIBE, "/topic/orders/" + authorizedOrderId + "/chat", principal);
        assertThat(interceptor.preSend(allowedOrderTopic, NO_OP_CHANNEL)).isSameAs(allowedOrderTopic);

        Message<?> allowedTrackingTopic = buildFrame(
                StompCommand.SUBSCRIBE, "/topic/orders/" + authorizedOrderId + "/tracking", principal);
        assertThat(interceptor.preSend(allowedTrackingTopic, NO_OP_CHANNEL)).isSameAs(allowedTrackingTopic);

        Message<?> nonCanonicalUuidTopic = buildFrame(
                StompCommand.SUBSCRIBE, "/topic/orders/" + authorizedOrderId.toString().toUpperCase() + "/chat", principal);
        assertThatThrownBy(() -> interceptor.preSend(nonCanonicalUuidTopic, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        Message<?> nonCanonicalTrackingTopic = buildFrame(
                StompCommand.SUBSCRIBE, "/topic/orders/" + authorizedOrderId.toString().toUpperCase() + "/tracking", principal);
        assertThatThrownBy(() -> interceptor.preSend(nonCanonicalTrackingTopic, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        Message<?> forbiddenOrderTopic = buildFrame(
                StompCommand.SUBSCRIBE, "/topic/orders/" + unauthorizedOrderId + "/chat", principal);
        assertThatThrownBy(() -> interceptor.preSend(forbiddenOrderTopic, NO_OP_CHANNEL))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        Message<?> forbiddenTrackingTopic = buildFrame(
                StompCommand.SUBSCRIBE, "/topic/orders/" + unauthorizedOrderId + "/tracking", principal);
        assertThatThrownBy(() -> interceptor.preSend(forbiddenTrackingTopic, NO_OP_CHANNEL))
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
