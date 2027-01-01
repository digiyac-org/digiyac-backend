package com.digiyac.core.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Bounded executor for outbound notification HTTP calls (Arkesel SMS, Resend Email)
 * so slow external providers never block core HTTP request threads inside {@code AFTER_COMMIT}.
 */
@Configuration
public class NotificationAsyncConfig {

    public static final String NOTIFICATION_EXECUTOR_BEAN = "notificationTaskExecutor";

    @Bean(name = NOTIFICATION_EXECUTOR_BEAN)
    public Executor notificationTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(256);
        executor.setThreadNamePrefix("digiyac-notify-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        // Never use CallerRunsPolicy so saturated external providers cannot stall API request threads.
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }
}
