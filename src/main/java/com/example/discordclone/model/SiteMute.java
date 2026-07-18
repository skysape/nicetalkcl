package com.example.discordclone.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "site_mutes")
public class SiteMute {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long targetUserId;

    @Column(length = 500)
    private String reason;

    @Column(nullable = false)
    private Long mutedByUserId;

    @Column(nullable = false)
    private Instant mutedAt = Instant.now();

    @Column(nullable = false)
    private Instant expiresAt;

    private boolean revoked = false;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getTargetUserId() { return targetUserId; }
    public void setTargetUserId(Long targetUserId) { this.targetUserId = targetUserId; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    public Long getMutedByUserId() { return mutedByUserId; }
    public void setMutedByUserId(Long mutedByUserId) { this.mutedByUserId = mutedByUserId; }

    public Instant getMutedAt() { return mutedAt; }
    public void setMutedAt(Instant mutedAt) { this.mutedAt = mutedAt; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }

    public boolean isRevoked() { return revoked; }
    public void setRevoked(boolean revoked) { this.revoked = revoked; }

    public boolean isActive() {
        return !revoked && Instant.now().isBefore(expiresAt);
    }
}
