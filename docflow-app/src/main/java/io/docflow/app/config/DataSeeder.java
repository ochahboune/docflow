package io.docflow.app.config;

import io.docflow.app.storage.entity.AppUserEntity;
import io.docflow.app.storage.entity.WorkspaceEntity;
import io.docflow.app.storage.repository.AppUserRepository;
import io.docflow.app.storage.repository.WorkspaceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(1)
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final WorkspaceRepository workspaceRepository;
    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public DataSeeder(WorkspaceRepository workspaceRepository,
                      AppUserRepository userRepository,
                      PasswordEncoder passwordEncoder) {
        this.workspaceRepository = workspaceRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (workspaceRepository.count() == 0) {
            WorkspaceEntity ws = new WorkspaceEntity("Default");
            workspaceRepository.save(ws);
            log.info("Created default workspace");
        }

        if (userRepository.count() == 0) {
            AppUserEntity admin = new AppUserEntity();
            admin.setUsername("admin");
            admin.setPasswordHash(passwordEncoder.encode("changeme"));
            admin.setRole("ADMIN");
            admin.setEnabled(true);
            userRepository.save(admin);
            log.info("Created admin user (password: changeme — change before production)");
        }
    }
}
