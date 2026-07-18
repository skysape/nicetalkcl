package com.example.discordclone.controller;

import com.example.discordclone.model.User;
import com.example.discordclone.repository.UserRepository;
import com.example.discordclone.service.PasswordValidator;
import com.example.discordclone.security.TokenStore;
import com.example.discordclone.util.IpUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenStore tokenStore;

    public AuthController(UserRepository userRepository, PasswordEncoder passwordEncoder, TokenStore tokenStore) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenStore = tokenStore;
    }

    public record RegisterRequest(String username, String password) {}
    public record LoginRequest(String usernameOrEmail, String password) {}

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody RegisterRequest req, HttpServletRequest request) {
        if (req.username() == null || req.username().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Введите логин"));
        }
        if (!PasswordValidator.isValid(req.password())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пароль должен быть не короче 8 символов и содержать только буквы и цифры"));
        }
        if (userRepository.existsByUsername(req.username().trim())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Такой логин уже занят"));
        }

        User user = new User();
        user.setUsername(req.username().trim());
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setNickname(req.username().trim());
        user.setLastPasswordChangeAt(Instant.now());
        user.setLastKnownIp(IpUtils.resolveClientIp(request));
        userRepository.save(user);

        String token = tokenStore.createToken(user.getId());
        return ResponseEntity.ok(buildLoginResponse(user, token));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest req, HttpServletRequest request) {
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
        user.setLastKnownIp(IpUtils.resolveClientIp(request));
        userRepository.save(user);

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
        result.put("siteRole", user.getSiteRole().name());
        return result;
    }
}
