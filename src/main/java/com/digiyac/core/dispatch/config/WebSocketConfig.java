package com.digiyac.core.dispatch.config;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.security.JwtTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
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

import java.util.List;
import java.util.UUID;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ALLOWED_OFFERS_DESTINATION = "/user/queue/offers";
    private static final String ALLOWED_CHAT_QUEUE_DESTINATION = "/user/queue/chat";
    private static final String TOPIC_ORDER_CHAT_PREFIX = "/topic/orders/";
    private static final String TOPIC_ORDER_CHAT_SUFFIX = "/chat";

    private final JwtTokenService jwtTokenService;
    private final IdentityFacade identityFacade;
    private final List<String> allowedOrigins;
    private final OrderChatSubscriptionAuthorizer orderChatAuthorizer;

    public WebSocketConfig(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            List<String> allowedOrigins
    ) {
        this(jwtTokenService, identityFacade, allowedOrigins, null);
    }

    @Autowired
    public WebSocketConfig(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            @Value("${digiyac.cors.allowed-origins:http://localhost:3000,http://127.0.0.1:3000,http://localhost:3001,http://127.0.0.1:3001,http://localhost:5173,http://127.0.0.1:5173,http://localhost:5174,http://127.0.0.1:5174}")
            List<String> allowedOrigins,
            @Autowired(required = false) OrderChatSubscriptionAuthorizer orderChatAuthorizer
    ) {
        this.jwtTokenService = jwtTokenService;
        this.identityFacade = identityFacade;
        this.allowedOrigins = allowedOrigins;
        this.orderChatAuthorizer = orderChatAuthorizer;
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
                if (StompCommand.CONNECT.equals(command)) {
                    String authHeader = accessor.getFirstNativeHeader(HttpHeaders.AUTHORIZATION);
                    if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
                        throw DomainException.unauthorized("Missing Bearer token on WebSocket CONNECT");
                    }
                    String token = authHeader.substring(BEARER_PREFIX.length()).trim();
                    AuthenticatedUser tokenUser = jwtTokenService.parseAndVerify(token);
                    UserSummary activeUser = requireActiveUser(tokenUser.userId());
                    var principal = new UsernamePasswordAuthenticationToken(
                            activeUser.id().toString(),
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + activeUser.role().name()))
                    );
                    accessor.setUser(principal);
                } else if (StompCommand.SUBSCRIBE.equals(command)) {
                    if (accessor.getUser() == null) {
                        throw DomainException.unauthorized("Authentication required for WebSocket SUBSCRIBE");
                    }
                    UUID userId = parsePrincipalUserId(accessor.getUser().getName());
                    UserSummary activeUser = requireActiveUser(userId);
                    String destination = accessor.getDestination();
                    if (!isAllowedSubscription(destination, activeUser)) {
                        throw DomainException.forbidden("Subscription to this destination is not permitted");
                    }
                } else if (StompCommand.SEND.equals(command)) {
                    if (accessor.getUser() == null) {
                        throw DomainException.unauthorized("Authentication required for WebSocket SEND");
                    }
                    String destination = accessor.getDestination();
                    if (destination == null || !destination.startsWith("/app/")) {
                        throw DomainException.forbidden("Direct broker SEND is not allowed");
                    }
                }
                return message;
            }
        };
    }

    private boolean isAllowedSubscription(String destination, UserSummary activeUser) {
        if (ALLOWED_OFFERS_DESTINATION.equals(destination) || ALLOWED_CHAT_QUEUE_DESTINATION.equals(destination)) {
            return true;
        }
        if (destination != null
                && destination.startsWith(TOPIC_ORDER_CHAT_PREFIX)
                && destination.endsWith(TOPIC_ORDER_CHAT_SUFFIX)) {
            String rawId = destination.substring(
                    TOPIC_ORDER_CHAT_PREFIX.length(),
                    destination.length() - TOPIC_ORDER_CHAT_SUFFIX.length()
            );
            try {
                UUID orderId = UUID.fromString(rawId);
                return orderChatAuthorizer != null
                        && orderChatAuthorizer.canAccessOrderChat(activeUser.id(), activeUser.role(), orderId);
            } catch (IllegalArgumentException ex) {
                return false;
            }
        }
        return false;
    }

    private UserSummary requireActiveUser(UUID userId) {
        UserSummary activeUser = identityFacade.requireActiveUser(userId);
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
}
