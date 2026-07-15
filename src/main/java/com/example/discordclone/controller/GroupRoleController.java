package com.example.discordclone.controller;

import com.example.discordclone.model.Group;
import com.example.discordclone.model.GroupMember;
import com.example.discordclone.model.GroupRole;
import com.example.discordclone.repository.GroupMemberRepository;
import com.example.discordclone.repository.GroupRepository;
import com.example.discordclone.repository.GroupRoleRepository;
import com.example.discordclone.security.CurrentUserHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/groups/{groupId}/roles")
public class GroupRoleController {

    private static final int MAX_ROLES_TOTAL = 10; // 2 базовых + до 8 своих

    private final GroupRoleRepository roleRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;

    public GroupRoleController(GroupRoleRepository roleRepository, GroupRepository groupRepository,
                                GroupMemberRepository groupMemberRepository) {
        this.roleRepository = roleRepository;
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
    }

    private Long me() {
        return CurrentUserHolder.get();
    }

    private boolean isOwner(Long groupId, Long userId) {
        return groupRepository.findById(groupId).map(g -> g.getOwnerId().equals(userId)).orElse(false);
    }

    private Map<String, Object> dto(GroupRole r) {
        return Map.ofEntries(
                Map.entry("id", r.getId()),
                Map.entry("groupId", r.getGroupId()),
                Map.entry("name", r.getName()),
                Map.entry("builtIn", r.isBuiltIn()),
                Map.entry("canEditOthersMessages", r.isCanEditOthersMessages()),
                Map.entry("canDeleteOthersMessages", r.isCanDeleteOthersMessages()),
                Map.entry("canKickMembers", r.isCanKickMembers()),
                Map.entry("canAddMembers", r.isCanAddMembers()),
                Map.entry("canMuteMembers", r.isCanMuteMembers()),
                Map.entry("canDeafenMembers", r.isCanDeafenMembers()),
                Map.entry("canMuteInChat", r.isCanMuteInChat()),
                Map.entry("slowModeSeconds", r.getSlowModeSeconds())
        );
    }

    @GetMapping
    public ResponseEntity<?> list(@PathVariable Long groupId) {
        Long myId = me();
        if (!groupMemberRepository.existsByGroupIdAndUserId(groupId, myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы не в этой группе"));
        }
        List<Map<String, Object>> roles = roleRepository.findByGroupId(groupId).stream().map(this::dto).toList();
        return ResponseEntity.ok(roles);
    }

    public record RoleRequest(String name, boolean canEditOthersMessages, boolean canDeleteOthersMessages,
                               boolean canKickMembers, boolean canAddMembers, boolean canMuteMembers,
                               boolean canDeafenMembers, boolean canMuteInChat, Integer slowModeSeconds) {}

    @PostMapping
    public ResponseEntity<?> create(@PathVariable Long groupId, @RequestBody RoleRequest req) {
        Long myId = me();
        if (!isOwner(groupId, myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Только создатель группы может управлять титулами"));
        }
        if (req.name() == null || req.name().isBlank() || req.name().length() > 32) {
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректное название титула"));
        }
        long total = roleRepository.countByGroupId(groupId);
        if (total >= MAX_ROLES_TOTAL) {
            return ResponseEntity.badRequest().body(Map.of("error", "Достигнут лимит титулов (максимум " + MAX_ROLES_TOTAL + ")"));
        }
        int slowMode = clampSlowMode(req.slowModeSeconds());

        GroupRole role = new GroupRole();
        role.setGroupId(groupId);
        role.setName(req.name().trim());
        role.setBuiltIn(false);
        applyPermissions(role, req, slowMode);
        roleRepository.save(role);

        return ResponseEntity.ok(dto(role));
    }

    @PutMapping("/{roleId}")
    public ResponseEntity<?> update(@PathVariable Long groupId, @PathVariable Long roleId, @RequestBody RoleRequest req) {
        Long myId = me();
        if (!isOwner(groupId, myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Только создатель группы может управлять титулами"));
        }
        Optional<GroupRole> rOpt = roleRepository.findById(roleId);
        if (rOpt.isEmpty() || !rOpt.get().getGroupId().equals(groupId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Титул не найден"));
        }
        GroupRole role = rOpt.get();
        if (req.name() != null && !req.name().isBlank()) role.setName(req.name().trim());
        int slowMode = clampSlowMode(req.slowModeSeconds());
        applyPermissions(role, req, slowMode);
        roleRepository.save(role);
        return ResponseEntity.ok(dto(role));
    }

    @DeleteMapping("/{roleId}")
    public ResponseEntity<?> delete(@PathVariable Long groupId, @PathVariable Long roleId) {
        Long myId = me();
        if (!isOwner(groupId, myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Только создатель группы может управлять титулами"));
        }
        Optional<GroupRole> rOpt = roleRepository.findById(roleId);
        if (rOpt.isEmpty() || !rOpt.get().getGroupId().equals(groupId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Титул не найден"));
        }
        if (rOpt.get().isBuiltIn()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Базовые титулы (владелец/участник) удалить нельзя"));
        }
        if (groupMemberRepository.countByRoleId(roleId) > 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "Титул назначен участникам, сначала снимите его"));
        }
        roleRepository.delete(rOpt.get());
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }

    /** Назначить титул участнику группы. */
    @PostMapping("/{roleId}/assign/{userId}")
    public ResponseEntity<?> assign(@PathVariable Long groupId, @PathVariable Long roleId, @PathVariable Long userId) {
        Long myId = me();
        if (!isOwner(groupId, myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Только создатель группы может назначать титулы"));
        }
        Optional<GroupRole> rOpt = roleRepository.findById(roleId);
        if (rOpt.isEmpty() || !rOpt.get().getGroupId().equals(groupId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Титул не найден"));
        }
        Optional<GroupMember> mOpt = groupMemberRepository.findByGroupIdAndUserId(groupId, userId);
        if (mOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пользователь не состоит в группе"));
        }
        GroupMember member = mOpt.get();
        member.setRoleId(roleId);
        groupMemberRepository.save(member);
        return ResponseEntity.ok(Map.of("status", "assigned"));
    }

    private int clampSlowMode(Integer value) {
        if (value == null) return 0;
        return Math.max(0, Math.min(60, value));
    }

    private void applyPermissions(GroupRole role, RoleRequest req, int slowMode) {
        role.setCanEditOthersMessages(req.canEditOthersMessages());
        role.setCanDeleteOthersMessages(req.canDeleteOthersMessages());
        role.setCanKickMembers(req.canKickMembers());
        role.setCanAddMembers(req.canAddMembers());
        role.setCanMuteMembers(req.canMuteMembers());
        role.setCanDeafenMembers(req.canDeafenMembers());
        role.setCanMuteInChat(req.canMuteInChat());
        role.setSlowModeSeconds(slowMode);
    }
}
