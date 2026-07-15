package com.example.discordclone.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/config")
public class ConfigController {

    @Value("${app.webrtc.turn.url:}")
    private String turnUrl;

    @Value("${app.webrtc.turn.username:}")
    private String turnUsername;

    @Value("${app.webrtc.turn.credential:}")
    private String turnCredential;

    @GetMapping("/ice-servers")
    public List<Map<String, Object>> iceServers() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(Map.of("urls", "stun:stun.l.google.com:19302"));
        if (turnUrl != null && !turnUrl.isBlank()) {
            list.add(Map.of("urls", turnUrl, "username", turnUsername, "credential", turnCredential));
        }
        return list;
    }
}
