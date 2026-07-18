package com.example.discordclone.util;

import jakarta.servlet.http.HttpServletRequest;

public class IpUtils {

    /** Учитывает X-Forwarded-For/X-Real-IP на случай реверс-прокси (например, при деплое в Docker за nginx). */
    public static String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }
}
