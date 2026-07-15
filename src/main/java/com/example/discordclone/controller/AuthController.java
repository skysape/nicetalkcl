package com.example.discordclone.controller;

import com.example.discordclone.model.User;
import com.example.discordclone.repository.UserRepository;
import com.example.discordclone.service.EmailService;
import com.example.discordclone.service.EmailVerificationService;
import com.example.discordclone.service.PasswordValidator;
import com.example.discordclone.security.TokenStore;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenStore tokenStore;
    private final EmailVerificationService emailVerificationService;
    private final EmailService emailService;

    public AuthController(UserRepository userRepository, PasswordEncoder passwordEncoder, TokenStore tokenStore,
                           EmailVerificationService emailVerificationService, EmailService emailService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenStore = tokenStore;
        this.emailVerificationService = emailVerificationService;
        this.emailService = emailService;
    }

    public record RegisterRequest(String username, String email, String password) {}
    public record ConfirmRequest(String email, String code) {}
    public record LoginRequest(String usernameOrEmail, String password) {}

    // Шаг 1: проверяем данные, генерируем код, шлём на почту
    @PostMapping("/register/request-code")
    public ResponseEntity<?> requestCode(@RequestBody RegisterRequest req) {
        if (req.username() == null || req.username().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Введите логин"));
        }
        if (req.email() == null || !EMAIL_PATTERN.matcher(req.email().trim()).matches()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректный e-mail"));
        }
        if (!PasswordValidator.isValid(req.password())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пароль должен быть не короче 8 символов и содержать только буквы и цифры"));
        }
        if (userRepository.existsByUsername(req.username())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Такой логин уже занят"));
        }
        String email = req.email().trim().toLowerCase();
        if (userRepository.existsByEmail(email)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Этот e-mail уже используется"));
        }

        String code = emailVerificationService.generateCode();
        String passwordHash = passwordEncoder.encode(req.password());
        emailVerificationService.putPendingRegistration(email, req.username().trim(), passwordHash, code);

        try {
            emailService.sendVerificationCode(email, code);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error",
                    "Не удалось отправить письмо. Проверьте настройки SMTP на сервере (application.properties)."));
        }

        return ResponseEntity.ok(Map.of("status", "code_sent"));
    }

    // Шаг 2: подтверждаем код и создаём аккаунт
    @PostMapping("/register/confirm")
    public ResponseEntity<?> confirm(@RequestBody ConfirmRequest req) {
        if (req.email() == null || req.code() == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Введите код"));
        }
        String email = req.email().trim().toLowerCase();
        EmailVerificationService.PendingRegistration pending = emailVerificationService.getPendingRegistration(email);
        if (pending == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Код истёк или не был запрошен, попробуйте снова"));
        }
        if (!pending.code.equals(req.code().trim())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Неверный код"));
        }
        if (userRepository.existsByUsername(pending.username)) {
            emailVerificationService.removePendingRegistration(email);
            return ResponseEntity.badRequest().body(Map.of("error", "Такой логин уже занят, начните регистрацию заново"));
        }

        User user = new User();
        user.setUsername(pending.username);
        user.setPasswordHash(pending.passwordHash);
        user.setNickname(pending.username);
        user.setEmail(pending.email);
        user.setEmailVerified(true);
        user.setLastPasswordChangeAt(Instant.now());
        userRepository.save(user);
        emailVerificationService.removePendingRegistration(email);

        String token = tokenStore.createToken(user.getId());
        return ResponseEntity.ok(buildLoginResponse(user, token));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest req) {
        if (req.usernameOrEmail() == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Неверный логин или пароль"));
        }
        String key = req.usernameOrEmail().trim();
        var userOpt = userRepository.findByUsername(key);
        if (userOpt.isEmpty()) {
            userOpt = userRepository.findByEmail(key.toLowerCase());
        }
        if (userOpt.isEmpty() || !passwordEncoder.matches(req.password() == null ? "" : req.password(), userOpt.get().getPasswordHash())) {
            return ResponseEntity.status(401).body(Map.of("error", "Неверный логин или пароль"));
        }
        User user = userOpt.get();
        String token = tokenStore.createToken(user.getId());
        return ResponseEntity.ok(buildLoginResponse(user, token));
    }

    private Map<String, Object> buildLoginResponse(User user, String token) {
        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("id", user.getId());
        result.put("username", user.getUsername());
        result.put("nickname", user.getNickname());
        result.put("avatarUrl", user.getAvatarUrl());
        result.put("language", user.getLanguage());
        result.put("theme", user.getTheme());
        return result;
    }
}
