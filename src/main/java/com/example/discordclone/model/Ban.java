package com.example.discordclone.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "bans")
public class Ban {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String ipAddress;

    // на кого был выписан бан (для лога/истории) - сам бан действует по IP
    private Long targetUserId;

    @Column(length = 500)
    private String reason;

    @Column(nullable = false)
    private Long bannedByUserId;

    @Column(nullable = false)
    private Instant bannedAt = Instant.now();

    @Column(nullable = false)
    private Instant expiresAt;

    // снят вручную раньше срока (unban)
    private boolean revoked = false;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }

    public Long getTargetUserId() { return targetUserId; }
    public void setTargetUserId(Long targetUserId) { this.targetUserId = targetUserId; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    public Long getBannedByUserId() { return bannedByUserId; }
    public void setBannedByUserId(Long bannedByUserId) { this.bannedByUserId = bannedByUserId; }

    public Instant getBannedAt() { return bannedAt; }
    public void setBannedAt(Instant bannedAt) { this.bannedAt = bannedAt; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }

    public boolean isRevoked() { return revoked; }
    public void setRevoked(boolean revoked) { this.revoked = revoked; }

    public boolean isActive() {
        return !revoked && Instant.now().isBefore(expiresAt);
    }
}
