package com.digiyac.core.identity.security;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserSummary;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.function.Supplier;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenService jwtTokenService;
    private final IdentityFacade identityFacade;
    private final Supplier<TokenRevocationPort> tokenRevocationPortSupplier;

    public JwtAuthenticationFilter(JwtTokenService jwtTokenService, IdentityFacade identityFacade) {
        this(jwtTokenService, identityFacade, (TokenRevocationPort) null);
    }

    public JwtAuthenticationFilter(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            TokenRevocationPort tokenRevocationPort
    ) {
        this.jwtTokenService = jwtTokenService;
        this.identityFacade = identityFacade;
        this.tokenRevocationPortSupplier = () -> tokenRevocationPort;
    }

    @Autowired
    public JwtAuthenticationFilter(
            JwtTokenService jwtTokenService,
            IdentityFacade identityFacade,
            ObjectProvider<TokenRevocationPort> tokenRevocationPortProvider
    ) {
        this.jwtTokenService = jwtTokenService;
        this.identityFacade = identityFacade;
        this.tokenRevocationPortSupplier = () ->
                tokenRevocationPortProvider != null ? tokenRevocationPortProvider.getIfAvailable() : null;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            try {
                JwtClaims claims = jwtTokenService.parseAndVerifyClaims(token);
                TokenRevocationPort revocationPort = tokenRevocationPortSupplier.get();
                if (revocationPort != null && revocationPort.isJtiRevoked(claims.jti())) {
                    SecurityContextHolder.clearContext();
                } else {
                    UserSummary activeUser = identityFacade.requireActiveUserForSession(
                            claims.user().userId(), claims.tokenVersion());
                    if (activeUser == null || activeUser.suspended()) {
                        SecurityContextHolder.clearContext();
                    } else {
                        AuthenticatedUser currentUser = new AuthenticatedUser(
                                activeUser.id(),
                                activeUser.role(),
                                activeUser.universityId(),
                                activeUser.phone()
                        );
                        var auth = new UsernamePasswordAuthenticationToken(
                                currentUser,
                                null,
                                List.of(new SimpleGrantedAuthority("ROLE_" + currentUser.role().name()))
                        );
                        SecurityContextHolder.getContext().setAuthentication(auth);
                    }
                }
            } catch (DomainException ex) {
                SecurityContextHolder.clearContext();
            }
        }
        filterChain.doFilter(request, response);
    }
}
