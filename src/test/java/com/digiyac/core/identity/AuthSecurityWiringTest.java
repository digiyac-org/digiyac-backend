package com.digiyac.core.identity;

import com.digiyac.core.dispatch.config.WebSocketConfig;
import com.digiyac.core.identity.controller.AuthController;
import com.digiyac.core.identity.repository.AuthRefreshTokenRepository;
import com.digiyac.core.identity.repository.PasswordResetTokenRepository;
import com.digiyac.core.identity.repository.RunnerProfileRepository;
import com.digiyac.core.identity.repository.UserRepository;
import com.digiyac.core.identity.security.JwtAuthenticationFilter;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.security.RedisTokenRevocationAdapter;
import com.digiyac.core.identity.security.TokenRevocationPort;
import com.digiyac.core.identity.service.AuthSessionService;
import com.digiyac.core.identity.service.IdentityService;
import com.digiyac.core.identity.service.LoggingPasswordResetDeliveryAdapter;
import com.digiyac.core.identity.service.PasswordResetNotificationListener;
import com.digiyac.core.identity.service.RefreshTokenRotationTx;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Verifies that all BE-11 identity/auth beans wire cleanly with circular references disabled.
 */
class AuthSecurityWiringTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withAllowCircularReferences(false)
            .withPropertyValues(
                    "digiyac.security.jwt.secret=super-secret-test-signing-key-32-bytes-minimum",
                    "digiyac.security.jwt.access-ttl-seconds=900",
                    "digiyac.security.jwt.refresh-ttl-seconds=2592000"
            )
            .withUserConfiguration(
                    StubBeansConfig.class,
                    JwtTokenService.class,
                    RedisTokenRevocationAdapter.class,
                    RefreshTokenRotationTx.class,
                    IdentityService.class,
                    AuthSessionService.class,
                    LoggingPasswordResetDeliveryAdapter.class,
                    PasswordResetNotificationListener.class,
                    JwtAuthenticationFilter.class,
                    WebSocketConfig.class,
                    AuthController.class
            );

    @Test
    void wiresAllBe11AuthBeansWithoutCircularReferences() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(JwtTokenService.class);
            assertThat(context).hasSingleBean(TokenRevocationPort.class);
            assertThat(context).hasSingleBean(RefreshTokenRotationTx.class);
            assertThat(context).hasSingleBean(IdentityService.class);
            assertThat(context).hasSingleBean(AuthSessionService.class);
            assertThat(context).hasSingleBean(JwtAuthenticationFilter.class);
            assertThat(context).hasSingleBean(WebSocketConfig.class);
            assertThat(context).hasSingleBean(AuthController.class);
        });
    }

    @Configuration
    static class StubBeansConfig {
        @Bean
        ObjectMapper objectMapper() { return new ObjectMapper(); }
        @Bean
        PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }
        @Bean
        UserRepository userRepository() { return mock(UserRepository.class); }
        @Bean
        RunnerProfileRepository runnerProfileRepository() { return mock(RunnerProfileRepository.class); }
        @Bean
        AuthRefreshTokenRepository authRefreshTokenRepository() { return mock(AuthRefreshTokenRepository.class); }
        @Bean
        PasswordResetTokenRepository passwordResetTokenRepository() { return mock(PasswordResetTokenRepository.class); }
        @Bean
        StringRedisTemplate stringRedisTemplate() { return mock(StringRedisTemplate.class); }
    }
}
