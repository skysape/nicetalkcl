package com.example.discordclone.model;

import jakarta.persistence.*;

@Entity
@Table(name = "group_roles")
public class GroupRole {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long groupId;

    @Column(nullable = false, length = 32)
    private String name;

    // встроенные роли по умолчанию (нельзя удалить): "Владелец" и "Участник"
    private boolean builtIn = false;

    private boolean canEditOthersMessages = false;
    private boolean canDeleteOthersMessages = false;
    private boolean canKickMembers = false;
    private boolean canAddMembers = false;
    private boolean canMuteMembers = false;
    private boolean canDeafenMembers = false;
    private boolean canMuteInChat = false;

    // защита от спама: минимальный интервал между сообщениями, 0-60 секунд
    private int slowModeSeconds = 0;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getGroupId() { return groupId; }
    public void setGroupId(Long groupId) { this.groupId = groupId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public boolean isBuiltIn() { return builtIn; }
    public void setBuiltIn(boolean builtIn) { this.builtIn = builtIn; }

    public boolean isCanEditOthersMessages() { return canEditOthersMessages; }
    public void setCanEditOthersMessages(boolean v) { this.canEditOthersMessages = v; }

    public boolean isCanDeleteOthersMessages() { return canDeleteOthersMessages; }
    public void setCanDeleteOthersMessages(boolean v) { this.canDeleteOthersMessages = v; }

    public boolean isCanKickMembers() { return canKickMembers; }
    public void setCanKickMembers(boolean v) { this.canKickMembers = v; }

    public boolean isCanAddMembers() { return canAddMembers; }
    public void setCanAddMembers(boolean v) { this.canAddMembers = v; }

    public boolean isCanMuteMembers() { return canMuteMembers; }
    public void setCanMuteMembers(boolean v) { this.canMuteMembers = v; }

    public boolean isCanDeafenMembers() { return canDeafenMembers; }
    public void setCanDeafenMembers(boolean v) { this.canDeafenMembers = v; }

    public boolean isCanMuteInChat() { return canMuteInChat; }
    public void setCanMuteInChat(boolean v) { this.canMuteInChat = v; }

    public int getSlowModeSeconds() { return slowModeSeconds; }
    public void setSlowModeSeconds(int slowModeSeconds) { this.slowModeSeconds = slowModeSeconds; }
}
