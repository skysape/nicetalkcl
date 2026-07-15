package com.example.discordclone.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "group_members")
public class GroupMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long groupId;

    @Column(nullable = false)
    private Long userId;

    private Long roleId;

    // принудительный мут/глушение голоса модератором (canMuteMembers/canDeafenMembers)
    private boolean mutedByModerator = false;
    private boolean deafenedByModerator = false;

    // мут в текстовом чате (canMuteInChat)
    private boolean mutedInChat = false;

    // для проверки slow-mode (минимальный интервал между сообщениями роли)
    private Instant lastMessageAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getGroupId() { return groupId; }
    public void setGroupId(Long groupId) { this.groupId = groupId; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public Long getRoleId() { return roleId; }
    public void setRoleId(Long roleId) { this.roleId = roleId; }

    public boolean isMutedByModerator() { return mutedByModerator; }
    public void setMutedByModerator(boolean v) { this.mutedByModerator = v; }

    public boolean isDeafenedByModerator() { return deafenedByModerator; }
    public void setDeafenedByModerator(boolean v) { this.deafenedByModerator = v; }

    public boolean isMutedInChat() { return mutedInChat; }
    public void setMutedInChat(boolean mutedInChat) { this.mutedInChat = mutedInChat; }

    public Instant getLastMessageAt() { return lastMessageAt; }
    public void setLastMessageAt(Instant lastMessageAt) { this.lastMessageAt = lastMessageAt; }
}
