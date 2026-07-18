package com.example.discordclone.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false, length = 32)
    private String username;

    @Column(nullable = false)
    private String passwordHash;

    @Column(length = 32)
    private String nickname;

    private String avatarUrl;

    @Column(unique = true, length = 128)
    private String email;

    private boolean emailVerified = false;

    // ru, be, pl, en
    @Column(length = 2)
    private String language = "en";

    // light, dark
    @Column(length = 8)
    private String theme = "dark";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private SiteRole siteRole = SiteRole.USER;

    private String lastKnownIp;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant lastNicknameChangeAt;
    private Instant lastUsernameChangeAt;
    private Instant lastPasswordChangeAt;
    private Instant lastEmailChangeAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }

    public String getNickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }

    public String getAvatarUrl() { return avatarUrl; }
    public void setAvatarUrl(String avatarUrl) { this.avatarUrl = avatarUrl; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public boolean isEmailVerified() { return emailVerified; }
    public void setEmailVerified(boolean emailVerified) { this.emailVerified = emailVerified; }

    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }

    public String getTheme() { return theme; }
    public void setTheme(String theme) { this.theme = theme; }

    public SiteRole getSiteRole() { return siteRole; }
    public void setSiteRole(SiteRole siteRole) { this.siteRole = siteRole; }

    public String getLastKnownIp() { return lastKnownIp; }
    public void setLastKnownIp(String lastKnownIp) { this.lastKnownIp = lastKnownIp; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getLastNicknameChangeAt() { return lastNicknameChangeAt; }
    public void setLastNicknameChangeAt(Instant v) { this.lastNicknameChangeAt = v; }

    public Instant getLastUsernameChangeAt() { return lastUsernameChangeAt; }
    public void setLastUsernameChangeAt(Instant v) { this.lastUsernameChangeAt = v; }

    public Instant getLastPasswordChangeAt() { return lastPasswordChangeAt; }
    public void setLastPasswordChangeAt(Instant v) { this.lastPasswordChangeAt = v; }

    public Instant getLastEmailChangeAt() { return lastEmailChangeAt; }
    public void setLastEmailChangeAt(Instant v) { this.lastEmailChangeAt = v; }
}
