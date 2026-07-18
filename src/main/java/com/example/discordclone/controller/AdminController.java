package com.example.discordclone.controller;

import com.example.discordclone.model.*;
import com.example.discordclone.repository.*;
import com.example.discordclone.security.CurrentUserHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final UserRepository userRepository;
    private final BanRepository banRepository;
    private final SiteMuteRepository siteMuteRepository;
    private final ModerationLogRepository logRepository;

    public AdminController(UserRepository userRepository, BanRepository banRepository,
                            SiteMuteRepository siteMuteRepository, ModerationLogRepository logRepository) {
        this.userRepository = userRepository;
        this.banRepository = banRepository;
        this.siteMuteRepository = siteMuteRepository;
        this.logRepository = logRepository;
    }

    private User me() {
        return userRepository.findById(CurrentUserHolder.get()).orElseThrow();
    }

    private boolean isStaff(User u) {
        return u.getSiteRole() == SiteRole.ADMIN || u.getSiteRole() == SiteRole.MODERATOR;
    }

    private ResponseEntity<?> requireStaff() {
        if (!isStaff(me())) {
            return ResponseEntity.status(403).body(Map.of("error", "Недостаточно прав"));
        }
        return null;
    }

    private ResponseEntity<?> requireAdmin() {
        if (me().getSiteRole() != SiteRole.ADMIN) {
            return ResponseEntity.status(403).body(Map.of("error", "Только для администратора"));
        }
        return null;
    }

    private Map<String, Object> userDto(User u) {
        SiteMute mute = siteMuteRepository
                .findFirstByTargetUserIdAndRevokedFalseAndExpiresAtAfterOrderByMutedAtDesc(u.getId(), Instant.now())
                .orElse(null);
        return new java.util.HashMap<>() {{
            put("id", u.getId());
            put("username", u.getUsername());
            put("nickname", u.getNickname() == null ? u.getUsername() : u.getNickname());
            put("avatarUrl", u.getAvatarUrl() == null ? "" : u.getAvatarUrl());
            put("email", u.getEmail() == null ? "" : u.getEmail());
            put("siteRole", u.getSiteRole().name());
            put("createdAt", u.getCreatedAt() == null ? 0 : u.getCreatedAt().toEpochMilli());
            put("lastKnownIp", u.getLastKnownIp() == null ? "" : u.getLastKnownIp());
            put("mutedUntil", mute == null ? 0 : mute.getExpiresAt().toEpochMilli());
            put("muteReason", mute == null ? "" : mute.getReason());
        }};
    }

    // ---------- Поиск / просмотр любого профиля ----------

    @GetMapping("/users/search")
    public ResponseEntity<?> searchUsers(@RequestParam("q") String q) {
        ResponseEntity<?> guard = requireStaff();
        if (guard != null) return guard;

        List<Map<String, Object>> result = userRepository
                .findTop20ByUsernameContainingIgnoreCaseOrNicknameContainingIgnoreCase(q, q)
                .stream().map(this::userDto).toList();
        return ResponseEntity.ok(result);
    }

    @GetMapping("/users/{userId}")
    public ResponseEntity<?> viewProfile(@PathVariable Long userId) {
        // Полный просмотр ЛЮБОГО профиля — только у администратора.
        ResponseEntity<?> guard = requireAdmin();
        if (guard != null) return guard;

        Optional<User> uOpt = userRepository.findById(userId);
        if (uOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Пользователь не найден"));
        return ResponseEntity.ok(userDto(uOpt.get()));
    }

    // ---------- Баны (по IP) ----------

    public record BanRequest(Long targetUserId, int hours, String reason) {}

    @PostMapping("/ban")
    public ResponseEntity<?> ban(@RequestBody BanRequest req) {
        ResponseEntity<?> guard = requireStaff();
        if (guard != null) return guard;

        if (req.hours() < 1 || req.hours() > 9999) {
            return ResponseEntity.badRequest().body(Map.of("error", "Длительность бана: от 1 до 9999 часов"));
        }
        if (req.reason() == null || req.reason().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Укажите причину"));
        }
        Optional<User> targetOpt = userRepository.findById(req.targetUserId());
        if (targetOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Пользователь не найден"));
        User target = targetOpt.get();
        if (target.getSiteRole() != SiteRole.USER) {
            return ResponseEntity.badRequest().body(Map.of("error", "Нельзя забанить админа/модератора"));
        }
        if (target.getLastKnownIp() == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "У пользователя ещё нет известного IP (не входил в систему)"));
        }

        Ban ban = new Ban();
        ban.setIpAddress(target.getLastKnownIp());
        ban.setTargetUserId(target.getId());
        ban.setReason(req.reason().trim());
        ban.setBannedByUserId(me().getId());
        ban.setExpiresAt(Instant.now().plus(req.hours(), ChronoUnit.HOURS));
        banRepository.save(ban);

        log(ModerationActionType.BAN, target.getId(), ban.getIpAddress(), req.reason(), req.hours());

        return ResponseEntity.ok(Map.of("status", "banned", "expiresAt", ban.getExpiresAt().toEpochMilli()));
    }

    @PostMapping("/unban/{banId}")
    public ResponseEntity<?> unban(@PathVariable Long banId) {
        ResponseEntity<?> guard = requireStaff();
        if (guard != null) return guard;

        Optional<Ban> banOpt = banRepository.findById(banId);
        if (banOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Бан не найден"));
        Ban ban = banOpt.get();
        ban.setRevoked(true);
        banRepository.save(ban);

        log(ModerationActionType.UNBAN, ban.getTargetUserId(), ban.getIpAddress(), null, null);
        return ResponseEntity.ok(Map.of("status", "unbanned"));
    }

    @GetMapping("/bans")
    public ResponseEntity<?> activeBans() {
        ResponseEntity<?> guard = requireStaff();
        if (guard != null) return guard;

        List<Map<String, Object>> result = banRepository.findByRevokedFalseAndExpiresAtAfterOrderByBannedAtDesc(Instant.now())
                .stream().map(b -> {
                    User target = b.getTargetUserId() == null ? null : userRepository.findById(b.getTargetUserId()).orElse(null);
                    User actor = userRepository.findById(b.getBannedByUserId()).orElse(null);
                    return Map.<String, Object>of(
                            "id", b.getId(),
                            "ipAddress", b.getIpAddress(),
                            "targetNickname", target == null ? "?" : target.getNickname(),
                            "actorNickname", actor == null ? "?" : actor.getNickname(),
                            "reason", b.getReason() == null ? "" : b.getReason(),
                            "expiresAt", b.getExpiresAt().toEpochMilli()
                    );
                }).toList();
        return ResponseEntity.ok(result);
    }

    // ---------- Муты (по всему сайту) ----------

    public record MuteRequest(Long targetUserId, int hours, String reason) {}

    @PostMapping("/mute")
    public ResponseEntity<?> mute(@RequestBody MuteRequest req) {
        ResponseEntity<?> guard = requireStaff();
        if (guard != null) return guard;

        if (req.hours() < 1 || req.hours() > 9999) {
            return ResponseEntity.badRequest().body(Map.of("error", "Длительность мута: от 1 до 9999 часов"));
        }
        if (req.reason() == null || req.reason().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Укажите причину"));
        }
        Optional<User> targetOpt = userRepository.findById(req.targetUserId());
        if (targetOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Пользователь не найден"));
        User target = targetOpt.get();
        if (target.getSiteRole() != SiteRole.USER) {
            return ResponseEntity.badRequest().body(Map.of("error", "Нельзя замутить админа/модератора"));
        }

        SiteMute mute = new SiteMute();
        mute.setTargetUserId(target.getId());
        mute.setReason(req.reason().trim());
        mute.setMutedByUserId(me().getId());
        mute.setExpiresAt(Instant.now().plus(req.hours(), ChronoUnit.HOURS));
        siteMuteRepository.save(mute);

        log(ModerationActionType.MUTE, target.getId(), null, req.reason(), req.hours());

        return ResponseEntity.ok(Map.of("status", "muted", "expiresAt", mute.getExpiresAt().toEpochMilli()));
    }

    @PostMapping("/unmute/{userId}")
    public ResponseEntity<?> unmute(@PathVariable Long userId) {
        ResponseEntity<?> guard = requireStaff();
        if (guard != null) return guard;

        List<SiteMute> active = siteMuteRepository.findByTargetUserIdAndRevokedFalseAndExpiresAtAfter(userId, Instant.now());
        active.forEach(m -> m.setRevoked(true));
        siteMuteRepository.saveAll(active);

        log(ModerationActionType.UNMUTE, userId, null, null, null);
        return ResponseEntity.ok(Map.of("status", "unmuted"));
    }

    // ---------- Модератор ----------

    @PostMapping("/grant-moderator/{userId}")
    public ResponseEntity<?> grantModerator(@PathVariable Long userId) {
        ResponseEntity<?> guard = requireAdmin();
        if (guard != null) return guard;

        Optional<User> uOpt = userRepository.findById(userId);
        if (uOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Пользователь не найден"));
        User u = uOpt.get();
        u.setSiteRole(SiteRole.MODERATOR);
        userRepository.save(u);

        log(ModerationActionType.GRANT_MODERATOR, u.getId(), null, null, null);
        return ResponseEntity.ok(Map.of("status", "granted"));
    }

    @PostMapping("/revoke-moderator/{userId}")
    public ResponseEntity<?> revokeModerator(@PathVariable Long userId) {
        ResponseEntity<?> guard = requireAdmin();
        if (guard != null) return guard;

        Optional<User> uOpt = userRepository.findById(userId);
        if (uOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Пользователь не найден"));
        User u = uOpt.get();
        if (u.getSiteRole() == SiteRole.MODERATOR) {
            u.setSiteRole(SiteRole.USER);
            userRepository.save(u);
        }

        log(ModerationActionType.REVOKE_MODERATOR, u.getId(), null, null, null);
        return ResponseEntity.ok(Map.of("status", "revoked"));
    }

    // ---------- Лог модерации ----------

    @GetMapping("/log")
    public ResponseEntity<?> log() {
        ResponseEntity<?> guard = requireStaff();
        if (guard != null) return guard;

        List<Map<String, Object>> result = logRepository.findTop200ByOrderByCreatedAtDesc().stream()
                .map(e -> {
                    User actor = userRepository.findById(e.getActorUserId()).orElse(null);
                    User target = e.getTargetUserId() == null ? null : userRepository.findById(e.getTargetUserId()).orElse(null);
                    Map<String, Object> m = new java.util.HashMap<>();
                    m.put("id", e.getId());
                    m.put("actionType", e.getActionType().name());
                    m.put("actorNickname", actor == null ? "?" : actor.getNickname());
                    m.put("targetNickname", target == null ? (e.getTargetIp() == null ? "-" : e.getTargetIp()) : target.getNickname());
                    m.put("reason", e.getReason() == null ? "" : e.getReason());
                    m.put("durationHours", e.getDurationHours() == null ? 0 : e.getDurationHours());
                    m.put("createdAt", e.getCreatedAt().toEpochMilli());
                    return m;
                }).toList();
        return ResponseEntity.ok(result);
    }

    private void log(ModerationActionType type, Long targetUserId, String targetIp, String reason, Integer hours) {
        ModerationLogEntry entry = new ModerationLogEntry();
        entry.setActionType(type);
        entry.setActorUserId(me().getId());
        entry.setTargetUserId(targetUserId);
        entry.setTargetIp(targetIp);
        entry.setReason(reason);
        entry.setDurationHours(hours);
        logRepository.save(entry);
    }
}
