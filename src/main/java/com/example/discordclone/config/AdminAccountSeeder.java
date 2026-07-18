package com.example.discordclone.config;

import com.example.discordclone.model.SiteRole;
import com.example.discordclone.model.User;
import com.example.discordclone.repository.UserRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * При первом запуске создаёт специальный аккаунт администратора "skysape",
 * если его ещё нет в базе. Пароль зафиксирован здесь (сгенерирован один раз) —
 * логин НЕ через e-mail, вход как у обычного пользователя: логин + пароль.
 *
 * Никнейм администратора отображается зелёным курсивом, модератора — синим
 * (см. .site-role-admin / .site-role-moderator в style.css и applySiteRoleStyle() в app.js).
 */
@Component
public class AdminAccountSeeder implements CommandLineRunner {

    // ВАЖНО: смени этот пароль после первого входа через Настройки -> Аккаунт,
    // особенно если репозиторий/образ публичный.
    public static final String ADMIN_USERNAME = "skysape";
    public static final String ADMIN_PASSWORD = "5SZqKGlBbRbGsl2ej7w7WdWFyazC";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public AdminAccountSeeder(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        if (userRepository.existsByUsername(ADMIN_USERNAME)) {
            return;
        }
        User admin = new User();
        admin.setUsername(ADMIN_USERNAME);
        admin.setNickname(ADMIN_USERNAME);
        admin.setPasswordHash(passwordEncoder.encode(ADMIN_PASSWORD));
        admin.setSiteRole(SiteRole.ADMIN);
        admin.setLastPasswordChangeAt(Instant.now());
        userRepository.save(admin);

        System.out.println("==============================================================");
        System.out.println(" Создан аккаунт администратора:");
        System.out.println(" Логин:  " + ADMIN_USERNAME);
        System.out.println(" Пароль: " + ADMIN_PASSWORD);
        System.out.println(" (смени пароль после первого входа в Настройках)");
        System.out.println("==============================================================");
    }
}
