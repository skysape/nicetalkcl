package com.example.discordclone.controller;

import com.example.discordclone.model.Group;
import com.example.discordclone.model.GroupChannel;
import com.example.discordclone.repository.GroupChannelRepository;
import com.example.discordclone.repository.GroupMemberRepository;
import com.example.discordclone.repository.GroupRepository;
import com.example.discordclone.security.CurrentUserHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/groups/{groupId}/channels")
public class GroupChannelController {

    private static final int MAX_PER_TYPE = 5;

    private final GroupChannelRepository channelRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;

    public GroupChannelController(GroupChannelRepository channelRepository, GroupRepository groupRepository,
                                   GroupMemberRepository groupMemberRepository) {
        this.channelRepository = channelRepository;
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
    }

    private Long me() {
        return CurrentUserHolder.get();
    }

    private Map<String, Object> dto(GroupChannel c) {
        return Map.of(
                "id", c.getId(),
                "groupId", c.getGroupId(),
                "type", c.getType().name(),
                "name", c.getName(),
                "description", c.getDescription() == null ? "" : c.getDescription()
        );
    }

    @GetMapping
    public ResponseEntity<?> list(@PathVariable Long groupId) {
        Long myId = me();
        if (!groupMemberRepository.existsByGroupIdAndUserId(groupId, myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы не в этой группе"));
        }
        List<Map<String, Object>> channels = channelRepository.findByGroupIdOrderByPositionAsc(groupId)
                .stream().map(this::dto).toList();
        return ResponseEntity.ok(channels);
    }

    public record CreateChannelRequest(String type, String name, String description) {}

    @PostMapping
    public ResponseEntity<?> create(@PathVariable Long groupId, @RequestBody CreateChannelRequest req) {
        Long myId = me();
        Optional<Group> gOpt = groupRepository.findById(groupId);
        if (gOpt.isEmpty() || !gOpt.get().getOwnerId().equals(myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Только создатель группы может управлять каналами"));
        }
        if (req.name() == null || req.name().isBlank() || req.name().length() > 64) {
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректное название канала"));
        }
        GroupChannel.Type type;
        try {
            type = GroupChannel.Type.valueOf(req.type());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректный тип канала"));
        }
        long existingCount = channelRepository.countByGroupIdAndType(groupId, type);
        if (existingCount >= MAX_PER_TYPE) {
            return ResponseEntity.badRequest().body(Map.of("error",
                    "Достигнут лимит каналов этого типа (максимум " + MAX_PER_TYPE + ")"));
        }
        if (req.description() != null && req.description().length() > 256) {
            return ResponseEntity.badRequest().body(Map.of("error", "Слишком длинное описание"));
        }

        GroupChannel c = new GroupChannel();
        c.setGroupId(groupId);
        c.setType(type);
        c.setName(req.name().trim());
        c.setDescription(req.description() == null ? "" : req.description().trim());
        c.setPosition((int) existingCount);
        channelRepository.save(c);

        return ResponseEntity.ok(dto(c));
    }

    public record UpdateChannelRequest(String name, String description) {}

    @PutMapping("/{channelId}")
    public ResponseEntity<?> update(@PathVariable Long groupId, @PathVariable Long channelId, @RequestBody UpdateChannelRequest req) {
        Long myId = me();
        Optional<Group> gOpt = groupRepository.findById(groupId);
        if (gOpt.isEmpty() || !gOpt.get().getOwnerId().equals(myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Только создатель группы может управлять каналами"));
        }
        Optional<GroupChannel> cOpt = channelRepository.findById(channelId);
        if (cOpt.isEmpty() || !cOpt.get().getGroupId().equals(groupId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Канал не найден"));
        }
        GroupChannel c = cOpt.get();
        if (req.name() != null && !req.name().isBlank()) c.setName(req.name().trim());
        if (req.description() != null) c.setDescription(req.description().trim());
        channelRepository.save(c);
        return ResponseEntity.ok(dto(c));
    }

    @DeleteMapping("/{channelId}")
    public ResponseEntity<?> delete(@PathVariable Long groupId, @PathVariable Long channelId) {
        Long myId = me();
        Optional<Group> gOpt = groupRepository.findById(groupId);
        if (gOpt.isEmpty() || !gOpt.get().getOwnerId().equals(myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Только создатель группы может управлять каналами"));
        }
        Optional<GroupChannel> cOpt = channelRepository.findById(channelId);
        if (cOpt.isEmpty() || !cOpt.get().getGroupId().equals(groupId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Канал не найден"));
        }
        channelRepository.delete(cOpt.get());
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }
}
