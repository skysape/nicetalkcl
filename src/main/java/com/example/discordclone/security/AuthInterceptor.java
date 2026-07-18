package com.example.discordclone.security;

import com.example.discordclone.model.Ban;
import com.example.discordclone.repository.BanRepository;
import com.example.discordclone.util.IpUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Component
public class AuthInterceptor implements HandlerInterceptor {

    private final TokenStore tokenStore;
    private final BanRepository banRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AuthInterceptor(TokenStore tokenStore, BanRepository banRepository) {
        this.tokenStore = tokenStore;
        this.banRepository = banRepository;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String path = request.getRequestURI();

        // Бан по IP действует на ЛЮБОЙ запрос к API, включая вход и регистрацию —
        // забаненный не должен иметь возможность даже зарегистрировать новый аккаунт с того же IP.
        if (path.startsWith("/api/")) {
            String ip = IpUtils.resolveClientIp(request);
            List<Ban> activeBans = banRepository.findByIpAddressAndRevokedFalseAndExpiresAtAfter(ip, Instant.now());
            if (!activeBans.isEmpty()) {
                Ban ban = activeBans.get(0);
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType("application/json;charset=UTF-8");
                String reasonPart = (ban.getReason() != null && !ban.getReason().isBlank()) ? (": " + ban.getReason()) : "";
                Map<String, Object> body = Map.of(
                        "error", "Вы заблокированы" + reasonPart,
                        "banned", true,
                        "expiresAt", ban.getExpiresAt().toEpochMilli()
                );
                response.getWriter().write(objectMapper.writeValueAsString(body));
                return false;
            }
        }

        String header = request.getHeader("Authorization");
        String token = null;
        if (header != null && header.startsWith("Bearer ")) {
            token = header.substring(7);
        }
        Long userId = tokenStore.getUserId(token);
        if (userId != null) {
            CurrentUserHolder.set(userId);
        }

        // Публичные пути, не требующие авторизации
        if (path.startsWith("/api/auth/")) {
            return true;
        }

        if (path.startsWith("/api/") && userId == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        CurrentUserHolder.clear();
    }
}
