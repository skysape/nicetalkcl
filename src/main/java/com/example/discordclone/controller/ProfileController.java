package com.example.discordclone.controller;

import com.example.discordclone.model.User;
import com.example.discordclone.repository.UserRepository;
import com.example.discordclone.security.CurrentUserHolder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/profile")
public class ProfileController {

    private final UserRepository userRepository;

    @Value("${app.upload.dir}")
    private String uploadDir;

    public ProfileController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    private User currentUser() {
        Long id = CurrentUserHolder.get();
        return userRepository.findById(id).orElseThrow();
    }

    @GetMapping("/me")
    public ResponseEntity<?> me() {
        User u = currentUser();
        Map<String, Object> result = new HashMap<>();
        result.put("id", u.getId());
        result.put("username", u.getUsername());
        result.put("nickname", u.getNickname() == null ? u.getUsername() : u.getNickname());
        result.put("avatarUrl", u.getAvatarUrl() == null ? "" : u.getAvatarUrl());
        result.put("language", u.getLanguage() == null ? "en" : u.getLanguage());
        result.put("theme", u.getTheme() == null ? "dark" : u.getTheme());
        result.put("email", u.getEmail() == null ? "" : u.getEmail());
        result.put("siteRole", u.getSiteRole().name());
        return ResponseEntity.ok(result);
    }

    public record LanguageRequest(String language) {}

    @PutMapping("/language")
    public ResponseEntity<?> setLanguage(@RequestBody LanguageRequest req) {
        if (req.language() == null || !req.language().matches("ru|be|pl|en")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Неподдерживаемый язык"));
        }
        User u = currentUser();
        u.setLanguage(req.language());
        userRepository.save(u);
        return ResponseEntity.ok(Map.of("language", u.getLanguage()));
    }

    @PostMapping("/avatar")
    public ResponseEntity<?> uploadAvatar(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Файл пуст"));
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Можно загружать только изображения"));
        }
        Path dir = Paths.get(uploadDir, "avatars");
        Files.createDirectories(dir);

        String ext = "";
        String original = file.getOriginalFilename();
        if (original != null && original.contains(".")) {
            ext = original.substring(original.lastIndexOf('.'));
        }
        String filename = UUID.randomUUID() + ext;
        Path target = dir.resolve(filename);
        file.transferTo(target);

        String url = "/uploads/avatars/" + filename;
        User u = currentUser();
        u.setAvatarUrl(url);
        userRepository.save(u);

        return ResponseEntity.ok(Map.of("avatarUrl", url));
    }
}
