package com.digiyac.core.dispatch.config;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.security.JwtClaims;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.security.TokenRevocationPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ALLOWED_OFFERS_DESTINATION = "/user/queue/offers";
    private static final String ALLOWED_CHAT_QUEUE_DESTINATION = "/user/queue/chat";
    private static final String ALLOWED_TRACKING_QUEUE_DESTINATION = "/user/queue/tracking";
    private static final String ALLOWED_ERRORS_QUEUE_DESTINATION = "/user/queue/errors";
    private static final String TOPIC_ORDER_PREFIX = "/topic/orders/";
    private static final String TOPIC_ORDER_CHAT_SUFFIX = "/chat";
    private static final String TOPIC_ORDER_TRACKING_SUFFIX = "/tracking";

    static final int STOMP_SEND_LIMIT_PER_MINUTE = 30;
    private static final long RATE_LIMIT_WINDOW_MILLIS = 60_000L;
    private static final int MAX_TRACKED_PRINCIPALS = 10_000;

    private final JwtTokenService jwtTokenService;
    private final IdentityFacade identityFacade;
    private final List<String> allowedOrigins;
    private final Supplier<OrderChatSubscriptionAuthorizer> orderChatAuthorizerSupplier;
    private final Supplier<TokenRevocationPort> tokenRevocationPortSupplier;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, Deque<Long>> stompSendBuckets = new ConcurrentHashMap<>();

    public WebSocketConfig(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            List<String> allowedOrigins
    ) {
        this(jwtTokenService, identityFacade, allowedOrigins, (OrderChatSubscriptionAuthorizer) null, null, Clock.systemUTC());
    }

    public WebSocketConfig(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            List<String> allowedOrigins,
            OrderChatSubscriptionAuthorizer orderChatAuthorizer
    ) {
        this(jwtTokenService, identityFacade, allowedOrigins, orderChatAuthorizer, null, Clock.systemUTC());
    }

    public WebSocketConfig(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            List<String> allowedOrigins,
            OrderChatSubscriptionAuthorizer orderChatAuthorizer,
            Clock clock
    ) {
        this(jwtTokenService, identityFacade, allowedOrigins, orderChatAuthorizer, null, clock);
    }

    public WebSocketConfig(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            List<String> allowedOrigins,
            OrderChatSubscriptionAuthorizer orderChatAuthorizer,
            TokenRevocationPort tokenRevocationPort,
            Clock clock
    ) {
        this.jwtTokenService = jwtTokenService;
        this.identityFacade = identityFacade;
        this.allowedOrigins = allowedOrigins;
        this.orderChatAuthorizerSupplier = () -> orderChatAuthorizer;
        this.tokenRevocationPortSupplier = () -> tokenRevocationPort;
        this.clock = clock;
    }

    @Autowired
    public WebSocketConfig(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            @Value("${digiyac.cors.allowed-origins:http://localhost:3000,http://127.0.0.1:3000,http://localhost:3001,http://127.0.0.1:3001,http://localhost:5173,http://127.0.0.1:5173,http://localhost:5174,http://127.0.0.1:5174}")
            List<String> allowedOrigins,
            ObjectProvider<OrderChatSubscriptionAuthorizer> orderChatAuthorizerProvider,
            ObjectProvider<TokenRevocationPort> tokenRevocationPortProvider
    ) {
        this.jwtTokenService = jwtTokenService;
        this.identityFacade = identityFacade;
        this.allowedOrigins = allowedOrigins;
        this.orderChatAuthorizerSupplier = () ->
                orderChatAuthorizerProvider != null ? orderChatAuthorizerProvider.getIfAvailable() : null;
        this.tokenRevocationPortSupplier = () ->
                tokenRevocationPortProvider != null ? tokenRevocationPortProvider.getIfAvailable() : null;
        this.clock = Clock.systemUTC();
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOrigins(allowedOrigins.toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic", "/queue");
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(createInboundChannelInterceptor());
    }

    ChannelInterceptor createInboundChannelInterceptor() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (accessor == null || accessor.getCommand() == null) {
                    return message;
                }
                StompCommand command = accessor.getCommand();
                if (StompCommand.CONNECT.equals(command) || StompCommand.STOMP.equals(command)) {
                    String authHeader = accessor.getFirstNativeHeader(HttpHeaders.AUTHORIZATION);
                    if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
                        throw DomainException.unauthorized("Missing Bearer token on WebSocket CONNECT");
                    }
                    String token = authHeader.substring(BEARER_PREFIX.length()).trim();
                    JwtClaims claims = jwtTokenService.parseAndVerifyClaims(token);
                    ensureTokenNotRevoked(claims.jti());
                    UserSummary activeUser = requireActiveUserForSession(
                            claims.user().userId(), claims.tokenVersion());
                    var principal = new UsernamePasswordAuthenticationToken(
                            activeUser.id().toString(),
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + activeUser.role().name()))
                    );
                    principal.setDetails(new WsSessionAuthDetails(
                            claims.jti(), claims.tokenVersion(), claims.expiresAt()));
                    accessor.setUser(principal);
                } else if (StompCommand.SUBSCRIBE.equals(command)) {
                    if (accessor.getUser() == null) {
                        throw DomainException.unauthorized("Authentication required for WebSocket SUBSCRIBE");
                    }
                    UUID userId = parsePrincipalUserId(accessor.getUser().getName());
                    UserSummary activeUser = verifyActivePrincipalSession(accessor.getUser(), userId);
                    String destination = accessor.getDestination();
                    if (!isAllowedSubscription(destination, activeUser)) {
                        throw DomainException.forbidden("Subscription to this destination is not permitted");
                    }
                } else if (StompCommand.SEND.equals(command)) {
                    if (accessor.getUser() == null) {
                        throw DomainException.unauthorized("Authentication required for WebSocket SEND");
                    }
                    UUID userId = parsePrincipalUserId(accessor.getUser().getName());
                    enforceStompSendRateLimit(userId);
                    verifyActivePrincipalSession(accessor.getUser(), userId);
                    String destination = accessor.getDestination();
                    if (destination == null || !destination.startsWith("/app/")) {
                        throw DomainException.forbidden("Direct broker SEND is not allowed");
                    }
                }
                return message;
            }
        };
    }

    private void enforceStompSendRateLimit(UUID userId) {
        long now = clock.millis();
        long cutoff = now - RATE_LIMIT_WINDOW_MILLIS;

        if (stompSendBuckets.size() >= MAX_TRACKED_PRINCIPALS && !stompSendBuckets.containsKey(userId)) {
            evictStaleBuckets(cutoff);
            if (stompSendBuckets.size() >= MAX_TRACKED_PRINCIPALS) {
                throw new DomainException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too many WebSocket messages; please slow down"
                );
            }
        }

        AtomicBoolean allowed = new AtomicBoolean(false);
        stompSendBuckets.compute(userId, (key, existing) -> {
            Deque<Long> timestamps = existing != null ? existing : new ArrayDeque<>();
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() < STOMP_SEND_LIMIT_PER_MINUTE) {
                timestamps.addLast(now);
                allowed.set(true);
            }
            return timestamps.isEmpty() ? null : timestamps;
        });

        if (!allowed.get()) {
            throw new DomainException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Too many WebSocket messages; please slow down"
            );
        }
    }

    private void evictStaleBuckets(long cutoff) {
        for (UUID key : stompSendBuckets.keySet()) {
            stompSendBuckets.computeIfPresent(key, (k, deque) -> {
                while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                    deque.pollFirst();
                }
                return deque.isEmpty() ? null : deque;
            });
        }
    }

    private boolean isAllowedSubscription(String destination, UserSummary activeUser) {
        if (ALLOWED_OFFERS_DESTINATION.equals(destination)
                || ALLOWED_CHAT_QUEUE_DESTINATION.equals(destination)
                || ALLOWED_TRACKING_QUEUE_DESTINATION.equals(destination)
                || ALLOWED_ERRORS_QUEUE_DESTINATION.equals(destination)) {
            return true;
        }
        return isAllowedOrderTopic(destination, TOPIC_ORDER_CHAT_SUFFIX, activeUser)
                || isAllowedOrderTopic(destination, TOPIC_ORDER_TRACKING_SUFFIX, activeUser);
    }

    private boolean isAllowedOrderTopic(String destination, String suffix, UserSummary activeUser) {
        if (destination == null
                || !destination.startsWith(TOPIC_ORDER_PREFIX)
                || !destination.endsWith(suffix)) {
            return false;
        }
        String rawId = destination.substring(
                TOPIC_ORDER_PREFIX.length(),
                destination.length() - suffix.length()
        );
        try {
            UUID orderId = UUID.fromString(rawId);
            if (!orderId.toString().equals(rawId)) {
                return false;
            }
            OrderChatSubscriptionAuthorizer authorizer = orderChatAuthorizerSupplier.get();
            if (authorizer == null) {
                return false;
            }
            return TOPIC_ORDER_TRACKING_SUFFIX.equals(suffix)
                    ? authorizer.canAccessOrderTracking(activeUser.id(), activeUser.role(), orderId)
                    : authorizer.canAccessOrderChat(activeUser.id(), activeUser.role(), orderId);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private UserSummary verifyActivePrincipalSession(Principal principal, UUID userId) {
        if (principal instanceof UsernamePasswordAuthenticationToken auth
                && auth.getDetails() instanceof WsSessionAuthDetails details) {
            if (details.expiresAt() == null || !details.expiresAt().isAfter(clock.instant())) {
                throw DomainException.unauthorized("WebSocket session expired");
            }
            ensureTokenNotRevoked(details.jti());
            return requireActiveUserForSession(userId, details.tokenVersion());
        }
        return requireActiveUser(userId);
    }

    private void ensureTokenNotRevoked(String jti) {
        TokenRevocationPort revocationPort = tokenRevocationPortSupplier.get();
        if (revocationPort != null && revocationPort.isJtiRevoked(jti)) {
            throw DomainException.unauthorized("Session has been revoked");
        }
    }

    private UserSummary requireActiveUser(UUID userId) {
        UserSummary activeUser = identityFacade.requireActiveUser(userId);
        if (activeUser == null || activeUser.suspended()) {
            throw DomainException.forbidden("User account is suspended");
        }
        return activeUser;
    }

    private UserSummary requireActiveUserForSession(UUID userId, long tokenVersion) {
        UserSummary activeUser = identityFacade.requireActiveUserForSession(userId, tokenVersion);
        if (activeUser == null || activeUser.suspended()) {
            throw DomainException.forbidden("User account is suspended");
        }
        return activeUser;
    }

    private static UUID parsePrincipalUserId(String principalName) {
        try {
            return UUID.fromString(principalName);
        } catch (RuntimeException ex) {
            throw DomainException.unauthorized("Invalid WebSocket principal");
        }
    }

    private record WsSessionAuthDetails(String jti, long tokenVersion, Instant expiresAt) {
    }
}
