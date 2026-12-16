package com.digiyac.core.admin.bootstrap;

import com.digiyac.core.identity.AdminIdentityFacade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class SuperAdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SuperAdminBootstrapRunner.class);

    private final AdminIdentityFacade adminIdentityFacade;
    private final String email;
    private final String phone;
    private final String fullName;
    private final String password;

    public SuperAdminBootstrapRunner(
            AdminIdentityFacade adminIdentityFacade,
            @Value("${digiyac.admin.bootstrap.email:}") String email,
            @Value("${digiyac.admin.bootstrap.phone:}") String phone,
            @Value("${digiyac.admin.bootstrap.full-name:DIGIYAC Lead Admin}") String fullName,
            @Value("${digiyac.admin.bootstrap.password:}") String password
    ) {
        this.adminIdentityFacade = adminIdentityFacade;
        this.email = email;
        this.phone = phone;
        this.fullName = fullName;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean created = adminIdentityFacade.bootstrapSuperAdminIfConfigured(email, phone, password, fullName);
        if (created) {
            log.info("Bootstrapped initial SUPER_ADMIN account for {}", email);
        }
    }
}
