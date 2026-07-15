package com.example.discordclone.controller;

import com.example.discordclone.model.User;
import com.example.discordclone.repository.UserRepository;
import com.example.discordclone.security.CurrentUserHolder;
import com.example.discordclone.service.EmailService;
import com.example.discordclone.service.EmailVerificationService;
import com.example.discordclone.service.PasswordValidator;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/account")
public class AccountController {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int NICKNAME_COOLDOWN_DAYS = 3;
    private static final int USERNAME_COOLDOWN_DAYS = 7;
    private static final int PASSWORD_COOLDOWN_DAYS = 30;
    private static final int EMAIL_COOLDOWN_DAYS = 30;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailVerificationService emailVerificationService;
    private final EmailService emailService;

    public AccountController(UserRepository userRepository, PasswordEncoder passwordEncoder,
                              EmailVerificationService emailVerificationService, EmailService emailService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailVerificationService = emailVerificationService;
        this.emailService = emailService;
    }

    private User me() {
        return userRepository.findById(CurrentUserHolder.get()).orElseThrow();
    }

    private String remainingCooldown(Instant lastChange, int cooldownDays) {
        if (lastChange == null) return null;
        Instant allowedAt = lastChange.plus(cooldownDays, ChronoUnit.DAYS);
        if (Instant.now().isBefore(allowedAt)) {
            Duration remaining = Duration.between(Instant.now(), allowedAt);
            long days = remaining.toDays();
            long hours = remaining.minusDays(days).toHours();
            return days > 0 ? (days + " дн. " + hours + " ч.") : (hours + " ч.");
        }
        return null;
    }

    public record NicknameRequest(String nickname) {}

    @PutMapping("/nickname")
    public ResponseEntity<?> changeNickname(@RequestBody NicknameRequest req) {
        User u = me();
        String remaining = remainingCooldown(u.getLastNicknameChangeAt(), NICKNAME_COOLDOWN_DAYS);
        if (remaining != null) {
            return ResponseEntity.status(429).body(Map.of("error", "Никнейм можно менять раз в " + NICKNAME_COOLDOWN_DAYS + " дня. Осталось: " + remaining));
        }
        if (req.nickname() == null || req.nickname().isBlank() || req.nickname().length() > 32) {
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректный никнейм"));
        }
        u.setNickname(req.nickname().trim());
        u.setLastNicknameChangeAt(Instant.now());
        userRepository.save(u);
        return ResponseEntity.ok(Map.of("nickname", u.getNickname()));
    }

    public record UsernameRequest(String username) {}

    @PutMapping("/username")
    public ResponseEntity<?> changeUsername(@RequestBody UsernameRequest req) {
        User u = me();
        String remaining = remainingCooldown(u.getLastUsernameChangeAt(), USERNAME_COOLDOWN_DAYS);
        if (remaining != null) {
            return ResponseEntity.status(429).body(Map.of("error", "Логин можно менять раз в " + USERNAME_COOLDOWN_DAYS + " дней. Осталось: " + remaining));
        }
        if (req.username() == null || req.username().isBlank() || req.username().length() > 32) {
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректный логин"));
        }
        if (userRepository.existsByUsername(req.username().trim())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Такой логин уже занят"));
        }
        u.setUsername(req.username().trim());
        u.setLastUsernameChangeAt(Instant.now());
        userRepository.save(u);
        return ResponseEntity.ok(Map.of("username", u.getUsername()));
    }

    public record PasswordRequest(String oldPassword, String newPassword) {}

    @PutMapping("/password")
    public ResponseEntity<?> changePassword(@RequestBody PasswordRequest req) {
        User u = me();
        String remaining = remainingCooldown(u.getLastPasswordChangeAt(), PASSWORD_COOLDOWN_DAYS);
        if (remaining != null) {
            return ResponseEntity.status(429).body(Map.of("error", "Пароль можно менять раз в " + PASSWORD_COOLDOWN_DAYS + " дней. Осталось: " + remaining));
        }
        if (req.oldPassword() == null || !passwordEncoder.matches(req.oldPassword(), u.getPasswordHash())) {
            return ResponseEntity.status(403).body(Map.of("error", "Текущий пароль неверен"));
        }
        if (!PasswordValidator.isValid(req.newPassword())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пароль должен быть не короче 8 символов и содержать только буквы и цифры"));
        }
        u.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        u.setLastPasswordChangeAt(Instant.now());
        userRepository.save(u);
        return ResponseEntity.ok(Map.of("status", "changed"));
    }

    public record EmailChangeRequest(String newEmail, String password) {}

    @PostMapping("/email/request-change")
    public ResponseEntity<?> requestEmailChange(@RequestBody EmailChangeRequest req) {
        User u = me();
        String remaining = remainingCooldown(u.getLastEmailChangeAt(), EMAIL_COOLDOWN_DAYS);
        if (remaining != null) {
            return ResponseEntity.status(429).body(Map.of("error", "Почту можно менять раз в " + EMAIL_COOLDOWN_DAYS + " дней. Осталось: " + remaining));
        }
        if (req.password() == null || !passwordEncoder.matches(req.password(), u.getPasswordHash())) {
            return ResponseEntity.status(403).body(Map.of("error", "Неверный пароль"));
        }
        if (req.newEmail() == null || !EMAIL_PATTERN.matcher(req.newEmail().trim()).matches()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректный e-mail"));
        }
        String newEmail = req.newEmail().trim().toLowerCase();
        if (userRepository.existsByEmail(newEmail)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Этот e-mail уже используется"));
        }

        String code = emailVerificationService.generateCode();
        emailVerificationService.putPendingEmailChange(u.getId(), newEmail, code);

        try {
            emailService.sendVerificationCode(newEmail, code);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error",
                    "Не удалось отправить письмо. Проверьте настройки SMTP на сервере (application.properties)."));
        }

        return ResponseEntity.ok(Map.of("status", "code_sent"));
    }

    public record ConfirmCodeRequest(String code) {}

    @PostMapping("/email/confirm-change")
    public ResponseEntity<?> confirmEmailChange(@RequestBody ConfirmCodeRequest req) {
        User u = me();
        EmailVerificationService.PendingEmailChange pending = emailVerificationService.getPendingEmailChange(u.getId());
        if (pending == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Код истёк или не был запрошен, попробуйте снова"));
        }
        if (req.code() == null || !pending.code.equals(req.code().trim())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Неверный код"));
        }
        u.setEmail(pending.newEmail);
        u.setEmailVerified(true);
        u.setLastEmailChangeAt(Instant.now());
        userRepository.save(u);
        emailVerificationService.removePendingEmailChange(u.getId());
        return ResponseEntity.ok(Map.of("email", u.getEmail()));
    }

    public record ThemeRequest(String theme) {}

    @PutMapping("/theme")
    public ResponseEntity<?> setTheme(@RequestBody ThemeRequest req) {
        if (req.theme() == null || !req.theme().matches("light|dark")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректная тема"));
        }
        User u = me();
        u.setTheme(req.theme());
        userRepository.save(u);
        return ResponseEntity.ok(Map.of("theme", u.getTheme()));
    }

    @GetMapping("/cooldowns")
    public ResponseEntity<?> cooldowns() {
        User u = me();
        return ResponseEntity.ok(Map.of(
                "nickname", remainingCooldown(u.getLastNicknameChangeAt(), NICKNAME_COOLDOWN_DAYS) == null,
                "username", remainingCooldown(u.getLastUsernameChangeAt(), USERNAME_COOLDOWN_DAYS) == null,
                "password", remainingCooldown(u.getLastPasswordChangeAt(), PASSWORD_COOLDOWN_DAYS) == null,
                "email", remainingCooldown(u.getLastEmailChangeAt(), EMAIL_COOLDOWN_DAYS) == null
        ));
    }
}
