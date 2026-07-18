package com.example.discordclone.controller;

import com.example.discordclone.model.*;
import com.example.discordclone.repository.*;
import com.example.discordclone.security.CurrentUserHolder;
import com.example.discordclone.websocket.RealtimeHub;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@RestController
@RequestMapping("/api/groups")
public class GroupController {

    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final GroupRoleRepository groupRoleRepository;
    private final GroupChannelRepository groupChannelRepository;
    private final UserRepository userRepository;
    private final FriendshipRepository friendshipRepository;
    private final RealtimeHub hub;

    public GroupController(GroupRepository groupRepository, GroupMemberRepository groupMemberRepository,
                            GroupRoleRepository groupRoleRepository, GroupChannelRepository groupChannelRepository,
                            UserRepository userRepository, FriendshipRepository friendshipRepository, RealtimeHub hub) {
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.groupRoleRepository = groupRoleRepository;
        this.groupChannelRepository = groupChannelRepository;
        this.userRepository = userRepository;
        this.friendshipRepository = friendshipRepository;
        this.hub = hub;
    }

    private Long me() {
        return CurrentUserHolder.get();
    }

    private boolean isOwner(Group g, Long userId) {
        return g.getOwnerId().equals(userId);
    }

    /** Есть ли у пользователя данное право в группе (владелец имеет все права всегда). */
    private boolean hasPermission(Long groupId, Long userId, java.util.function.Predicate<GroupRole> check) {
        Optional<Group> gOpt = groupRepository.findById(groupId);
        if (gOpt.isPresent() && isOwner(gOpt.get(), userId)) return true;
        Optional<GroupMember> mOpt = groupMemberRepository.findByGroupIdAndUserId(groupId, userId);
        if (mOpt.isEmpty() || mOpt.get().getRoleId() == null) return false;
        Optional<GroupRole> rOpt = groupRoleRepository.findById(mOpt.get().getRoleId());
        return rOpt.filter(check::test).isPresent();
    }

    public record CreateGroupRequest(String name) {}

    @PostMapping
    public ResponseEntity<?> create(@RequestBody CreateGroupRequest req) {
        if (req.name() == null || req.name().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Введите название группы"));
        }
        Long myId = me();
        Group g = new Group();
        g.setName(req.name().trim());
        g.setOwnerId(myId);
        groupRepository.save(g);

        GroupRole ownerRole = new GroupRole();
        ownerRole.setGroupId(g.getId());
        ownerRole.setName("Владелец");
        ownerRole.setBuiltIn(true);
        ownerRole.setCanEditOthersMessages(true);
        ownerRole.setCanDeleteOthersMessages(true);
        ownerRole.setCanKickMembers(true);
        ownerRole.setCanAddMembers(true);
        ownerRole.setCanMuteMembers(true);
        ownerRole.setCanDeafenMembers(true);
        ownerRole.setCanMuteInChat(true);
        groupRoleRepository.save(ownerRole);

        GroupRole memberRole = new GroupRole();
        memberRole.setGroupId(g.getId());
        memberRole.setName("Участник");
        memberRole.setBuiltIn(true);
        groupRoleRepository.save(memberRole);

        GroupMember owner = new GroupMember();
        owner.setGroupId(g.getId());
        owner.setUserId(myId);
        owner.setRoleId(ownerRole.getId());
        groupMemberRepository.save(owner);

        GroupChannel textChannel = new GroupChannel();
        textChannel.setGroupId(g.getId());
        textChannel.setType(GroupChannel.Type.TEXT);
        textChannel.setName("общий");
        textChannel.setDescription("");
        textChannel.setPosition(0);
        groupChannelRepository.save(textChannel);

        GroupChannel voiceChannel = new GroupChannel();
        voiceChannel.setGroupId(g.getId());
        voiceChannel.setType(GroupChannel.Type.VOICE);
        voiceChannel.setName("Голосовой");
        voiceChannel.setDescription("");
        voiceChannel.setPosition(0);
        groupChannelRepository.save(voiceChannel);

        return ResponseEntity.ok(Map.of("id", g.getId(), "name", g.getName()));
    }

    @GetMapping
    public List<Map<String, Object>> myGroups() {
        Long myId = me();
        List<GroupMember> memberships = groupMemberRepository.findByUserId(myId);
        return memberships.stream()
                .map(m -> groupRepository.findById(m.getGroupId()).orElse(null))
                .filter(g -> g != null)
                .map(g -> {
                    List<GroupMember> members = groupMemberRepository.findByGroupId(g.getId());
                    long onlineCount = members.stream().filter(gm -> hub.isOnline(gm.getUserId())).count();
                    return Map.<String, Object>of(
                            "id", g.getId(),
                            "name", g.getName(),
                            "ownerId", g.getOwnerId(),
                            "memberCount", members.size(),
                            "onlineCount", onlineCount
                    );
                })
                .toList();
    }

    @GetMapping("/{groupId}/members")
    public ResponseEntity<?> members(@PathVariable Long groupId) {
        Long myId = me();
        if (!groupMemberRepository.existsByGroupIdAndUserId(groupId, myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы не состоите в этой группе"));
        }
        List<Map<String, Object>> members = groupMemberRepository.findByGroupId(groupId).stream()
                .map(gm -> {
                    User u = userRepository.findById(gm.getUserId()).orElse(null);
                    if (u == null) return null;
                    GroupRole role = gm.getRoleId() != null ? groupRoleRepository.findById(gm.getRoleId()).orElse(null) : null;
                    Map<String, Object> map = new java.util.HashMap<>();
                    map.put("id", u.getId());
                    map.put("username", u.getUsername());
                    map.put("nickname", u.getNickname() == null ? u.getUsername() : u.getNickname());
                    map.put("avatarUrl", u.getAvatarUrl() == null ? "" : u.getAvatarUrl());
                    map.put("online", hub.isOnline(u.getId()));
                    map.put("roleId", gm.getRoleId());
                    map.put("roleName", role == null ? "" : role.getName());
                    map.put("mutedInChat", gm.isMutedInChat());
                    map.put("siteRole", u.getSiteRole().name());
                    return map;
                })
                .filter(m -> m != null)
                .toList();
        return ResponseEntity.ok(members);
    }

    /** Список друзей, которых ещё можно добавить в эту группу (для окна выбора участников). */
    @GetMapping("/{groupId}/addable-friends")
    public ResponseEntity<?> addableFriends(@PathVariable Long groupId) {
        Long myId = me();
        if (!groupMemberRepository.existsByGroupIdAndUserId(groupId, myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы не состоите в этой группе"));
        }
        Set<Long> existingMemberIds = new HashSet<>();
        groupMemberRepository.findByGroupId(groupId).forEach(gm -> existingMemberIds.add(gm.getUserId()));

        List<Friendship> accepted = friendshipRepository.findByRequesterIdAndStatusOrReceiverIdAndStatus(
                myId, FriendStatus.ACCEPTED, myId, FriendStatus.ACCEPTED);

        List<Map<String, Object>> result = accepted.stream()
                .map(f -> f.getRequesterId().equals(myId) ? f.getReceiverId() : f.getRequesterId())
                .filter(friendId -> !existingMemberIds.contains(friendId))
                .distinct()
                .map(friendId -> userRepository.findById(friendId).orElse(null))
                .filter(u -> u != null)
                .map(u -> Map.<String, Object>of(
                        "id", u.getId(),
                        "username", u.getUsername(),
                        "nickname", u.getNickname() == null ? u.getUsername() : u.getNickname(),
                        "avatarUrl", u.getAvatarUrl() == null ? "" : u.getAvatarUrl()
                )).toList();

        return ResponseEntity.ok(result);
    }

    @PostMapping("/{groupId}/members/{username}")
    public ResponseEntity<?> addMember(@PathVariable Long groupId, @PathVariable String username) {
        Long myId = me();
        Optional<Group> gOpt = groupRepository.findById(groupId);
        if (gOpt.isEmpty()) {
            return ResponseEntity.status(403).body(Map.of("error", "Группа не найдена"));
        }
        if (!hasPermission(groupId, myId, GroupRole::isCanAddMembers)) {
            return ResponseEntity.status(403).body(Map.of("error", "Нет прав добавлять участников"));
        }
        Optional<User> uOpt = userRepository.findByUsername(username);
        if (uOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пользователь не найден"));
        }
        if (groupMemberRepository.existsByGroupIdAndUserId(groupId, uOpt.get().getId())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пользователь уже в группе"));
        }
        List<GroupRole> roles = groupRoleRepository.findByGroupId(groupId);
        GroupRole defaultRole = roles.stream().filter(r -> !r.isCanEditOthersMessages() && !r.isCanKickMembers()
                        && !r.isCanAddMembers() && r.isBuiltIn())
                .findFirst().orElse(roles.isEmpty() ? null : roles.get(0));

        GroupMember gm = new GroupMember();
        gm.setGroupId(groupId);
        gm.setUserId(uOpt.get().getId());
        gm.setRoleId(defaultRole == null ? null : defaultRole.getId());
        groupMemberRepository.save(gm);

        Group g = gOpt.get();
        hub.sendTo(uOpt.get().getId(), "added_to_group", Map.of("groupId", g.getId(), "groupName", g.getName()));

        return ResponseEntity.ok(Map.of("status", "added"));
    }

    @PostMapping("/{groupId}/members/{userId}/kick")
    public ResponseEntity<?> kick(@PathVariable Long groupId, @PathVariable Long userId) {
        Long myId = me();
        Optional<Group> gOpt = groupRepository.findById(groupId);
        if (gOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Группа не найдена"));
        if (gOpt.get().getOwnerId().equals(userId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Нельзя исключить создателя группы"));
        }
        if (!hasPermission(groupId, myId, GroupRole::isCanKickMembers)) {
            return ResponseEntity.status(403).body(Map.of("error", "Нет прав исключать участников"));
        }
        groupMemberRepository.deleteByGroupIdAndUserId(groupId, userId);
        hub.sendTo(userId, "kicked_from_group", Map.of("groupId", groupId, "groupName", gOpt.get().getName()));
        return ResponseEntity.ok(Map.of("status", "kicked"));
    }

    public record MuteChatRequest(boolean muted) {}

    @PutMapping("/{groupId}/members/{userId}/mute-chat")
    public ResponseEntity<?> muteInChat(@PathVariable Long groupId, @PathVariable Long userId, @RequestBody MuteChatRequest req) {
        Long myId = me();
        if (!hasPermission(groupId, myId, GroupRole::isCanMuteInChat)) {
            return ResponseEntity.status(403).body(Map.of("error", "Нет прав заглушать участников в чате"));
        }
        Optional<GroupMember> mOpt = groupMemberRepository.findByGroupIdAndUserId(groupId, userId);
        if (mOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Участник не найден"));
        GroupMember gm = mOpt.get();
        gm.setMutedInChat(req.muted());
        groupMemberRepository.save(gm);
        hub.sendTo(userId, "chat_mute_changed", Map.of("groupId", groupId, "muted", req.muted()));
        return ResponseEntity.ok(Map.of("status", "ok"));
    }
}
