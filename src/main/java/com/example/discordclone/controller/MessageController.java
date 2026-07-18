package com.example.discordclone.controller;

import com.example.discordclone.model.*;
import com.example.discordclone.repository.*;
import com.example.discordclone.security.CurrentUserHolder;
import com.example.discordclone.websocket.RealtimeHub;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/messages")
public class MessageController {

    private final MessageRepository messageRepository;
    private final UserRepository userRepository;
    private final FriendshipRepository friendshipRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final GroupRoleRepository groupRoleRepository;
    private final GroupChannelRepository groupChannelRepository;
    private final ReactionRepository reactionRepository;
    private final SiteMuteRepository siteMuteRepository;
    private final RealtimeHub hub;

    public MessageController(MessageRepository messageRepository, UserRepository userRepository,
                              FriendshipRepository friendshipRepository, GroupMemberRepository groupMemberRepository,
                              GroupRoleRepository groupRoleRepository, GroupChannelRepository groupChannelRepository,
                              ReactionRepository reactionRepository, SiteMuteRepository siteMuteRepository, RealtimeHub hub) {
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.friendshipRepository = friendshipRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.groupRoleRepository = groupRoleRepository;
        this.groupChannelRepository = groupChannelRepository;
        this.reactionRepository = reactionRepository;
        this.siteMuteRepository = siteMuteRepository;
        this.hub = hub;
    }

    private boolean isSiteMuted(Long userId) {
        return !siteMuteRepository.findByTargetUserIdAndRevokedFalseAndExpiresAtAfter(userId, Instant.now()).isEmpty();
    }

    private Long me() {
        return CurrentUserHolder.get();
    }

    public record SendMessageRequest(String content) {}
    public record EditMessageRequest(String content) {}
    public record ReactionRequest(String emoji) {}

    private Map<String, Object> dto(Message m) {
        return dto(m, me());
    }

    private Map<String, Object> dto(Message m, Long viewerId) {
        List<Reaction> reactions = reactionRepository.findByMessageId(m.getId());
        Map<String, List<Long>> byEmoji = new LinkedHashMap<>();
        for (Reaction r : reactions) {
            byEmoji.computeIfAbsent(r.getEmoji(), k -> new ArrayList<>()).add(r.getUserId());
        }
        List<Map<String, Object>> reactionSummary = byEmoji.entrySet().stream()
                .map(e -> Map.<String, Object>of(
                        "emoji", e.getKey(),
                        "count", e.getValue().size(),
                        "reactedByMe", e.getValue().contains(viewerId)
                )).toList();

        Map<String, Object> map = new HashMap<>();
        map.put("id", m.getId());
        map.put("senderId", m.getSenderId());
        map.put("receiverId", m.getReceiverId() == null ? 0 : m.getReceiverId());
        map.put("channelId", m.getChannelId() == null ? 0 : m.getChannelId());
        map.put("content", m.getContent());
        map.put("createdAt", m.getCreatedAt().toEpochMilli());
        map.put("edited", m.isEdited());
        map.put("reactions", reactionSummary);
        return map;
    }

    private boolean areFriends(Long a, Long b) {
        return friendshipRepository.findByRequesterIdAndReceiverId(a, b)
                .filter(f -> f.getStatus() == FriendStatus.ACCEPTED).isPresent()
                || friendshipRepository.findByRequesterIdAndReceiverId(b, a)
                .filter(f -> f.getStatus() == FriendStatus.ACCEPTED).isPresent();
    }

    // ---------- Личные сообщения ----------

    @GetMapping("/direct/{friendId}")
    public ResponseEntity<?> directHistory(@PathVariable Long friendId) {
        Long myId = me();
        if (!areFriends(myId, friendId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы не друзья"));
        }
        List<Map<String, Object>> messages = messageRepository.findDirectMessages(myId, friendId)
                .stream().map(this::dto).toList();
        return ResponseEntity.ok(messages);
    }

    @PostMapping("/direct/{friendId}")
    public ResponseEntity<?> sendDirect(@PathVariable Long friendId, @RequestBody SendMessageRequest req) {
        Long myId = me();
        if (req.content() == null || req.content().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пустое сообщение"));
        }
        if (!areFriends(myId, friendId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы не друзья"));
        }
        if (isSiteMuted(myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы замьючены администрацией и не можете отправлять сообщения"));
        }
        Message m = new Message();
        m.setSenderId(myId);
        m.setReceiverId(friendId);
        m.setContent(req.content().trim());
        messageRepository.save(m);

        Map<String, Object> dto = dto(m);
        hub.sendTo(friendId, "new_direct_message", dto);

        return ResponseEntity.ok(dto);
    }

    // ---------- Сообщения в текстовом канале группы ----------

    @GetMapping("/channel/{channelId}")
    public ResponseEntity<?> channelHistory(@PathVariable Long channelId) {
        Long myId = me();
        Optional<GroupChannel> chOpt = groupChannelRepository.findById(channelId);
        if (chOpt.isEmpty() || !groupMemberRepository.existsByGroupIdAndUserId(chOpt.get().getGroupId(), myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Нет доступа к каналу"));
        }
        List<Map<String, Object>> messages = messageRepository.findByChannelIdOrderByCreatedAtAsc(channelId)
                .stream().map(this::dto).toList();
        return ResponseEntity.ok(messages);
    }

    @PostMapping("/channel/{channelId}")
    public ResponseEntity<?> sendChannel(@PathVariable Long channelId, @RequestBody SendMessageRequest req) {
        Long myId = me();
        if (req.content() == null || req.content().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пустое сообщение"));
        }
        Optional<GroupChannel> chOpt = groupChannelRepository.findById(channelId);
        if (chOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Канал не найден"));
        }
        GroupChannel channel = chOpt.get();
        Long groupId = channel.getGroupId();

        Optional<GroupMember> memberOpt = groupMemberRepository.findByGroupIdAndUserId(groupId, myId);
        if (memberOpt.isEmpty()) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы не в этой группе"));
        }
        GroupMember member = memberOpt.get();
        if (member.isMutedInChat()) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы заглушены в чате этой группы"));
        }
        if (isSiteMuted(myId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Вы замьючены администрацией и не можете отправлять сообщения"));
        }

        GroupRole role = member.getRoleId() != null ? groupRoleRepository.findById(member.getRoleId()).orElse(null) : null;
        int slowMode = role == null ? 0 : role.getSlowModeSeconds();
        if (slowMode > 0 && member.getLastMessageAt() != null) {
            long secondsSince = Instant.now().getEpochSecond() - member.getLastMessageAt().getEpochSecond();
            if (secondsSince < slowMode) {
                long wait = slowMode - secondsSince;
                return ResponseEntity.status(429).body(Map.of("error", "Подождите ещё " + wait + " сек. (антиспам)"));
            }
        }

        Message m = new Message();
        m.setSenderId(myId);
        m.setChannelId(channelId);
        m.setContent(req.content().trim());
        messageRepository.save(m);

        member.setLastMessageAt(Instant.now());
        groupMemberRepository.save(member);

        Map<String, Object> dto = dto(m);
        List<Long> memberIds = groupMemberRepository.findByGroupId(groupId).stream()
                .map(GroupMember::getUserId)
                .filter(id -> !id.equals(myId))
                .toList();
        hub.broadcastTo(memberIds, "new_channel_message", dto);

        return ResponseEntity.ok(dto);
    }

    // ---------- Редактирование / удаление ----------

    @PutMapping("/{messageId}")
    public ResponseEntity<?> edit(@PathVariable Long messageId, @RequestBody EditMessageRequest req) {
        Long myId = me();
        if (req.content() == null || req.content().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Пустое сообщение"));
        }
        Optional<Message> mOpt = messageRepository.findById(messageId);
        if (mOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Сообщение не найдено"));
        Message m = mOpt.get();

        if (!canModify(m, myId, GroupRole::isCanEditOthersMessages)) {
            return ResponseEntity.status(403).body(Map.of("error", "Нет прав редактировать это сообщение"));
        }
        m.setContent(req.content().trim());
        m.setEdited(true);
        messageRepository.save(m);

        Map<String, Object> dto = dto(m);
        broadcastPerViewerUpdate(m, "message_edited");
        return ResponseEntity.ok(dto);
    }

    @DeleteMapping("/{messageId}")
    public ResponseEntity<?> delete(@PathVariable Long messageId) {
        Long myId = me();
        Optional<Message> mOpt = messageRepository.findById(messageId);
        if (mOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Сообщение не найдено"));
        Message m = mOpt.get();

        if (!canModify(m, myId, GroupRole::isCanDeleteOthersMessages)) {
            return ResponseEntity.status(403).body(Map.of("error", "Нет прав удалять это сообщение"));
        }
        reactionRepository.deleteAll(reactionRepository.findByMessageId(messageId));
        messageRepository.delete(m);

        notifyMessageUpdate(m, "message_deleted", Map.of("id", messageId,
                "channelId", m.getChannelId() == null ? 0 : m.getChannelId(),
                "receiverId", m.getReceiverId() == null ? 0 : m.getReceiverId()));
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }

    private boolean canModify(Message m, Long myId, java.util.function.Predicate<GroupRole> permissionCheck) {
        if (m.getSenderId().equals(myId)) return true;
        if (m.getChannelId() == null) return false; // личные сообщения нельзя модерировать чужие
        GroupChannel channel = groupChannelRepository.findById(m.getChannelId()).orElse(null);
        if (channel == null) return false;
        Optional<GroupMember> memberOpt = groupMemberRepository.findByGroupIdAndUserId(channel.getGroupId(), myId);
        if (memberOpt.isEmpty()) return false;
        GroupMember member = memberOpt.get();
        if (member.getRoleId() == null) return false;
        GroupRole role = groupRoleRepository.findById(member.getRoleId()).orElse(null);
        return role != null && permissionCheck.test(role);
    }

    private void notifyMessageUpdate(Message m, String type, Map<String, Object> payload) {
        if (m.getReceiverId() != null) {
            Long other = m.getSenderId().equals(me()) ? m.getReceiverId() : m.getSenderId();
            hub.sendTo(other, type, payload);
        } else if (m.getChannelId() != null) {
            GroupChannel channel = groupChannelRepository.findById(m.getChannelId()).orElse(null);
            if (channel != null) {
                List<Long> memberIds = groupMemberRepository.findByGroupId(channel.getGroupId()).stream()
                        .map(GroupMember::getUserId).toList();
                hub.broadcastTo(memberIds, type, payload);
            }
        }
    }

    /**
     * Как notifyMessageUpdate, но пересчитывает dto (включая reactedByMe) ОТДЕЛЬНО для
     * каждого получателя — иначе получатель видел бы "reactedByMe" того, кто прислал событие,
     * а не своё собственное значение.
     */
    private void broadcastPerViewerUpdate(Message m, String type) {
        Long myId = me();
        if (m.getReceiverId() != null) {
            Long other = m.getSenderId().equals(myId) ? m.getReceiverId() : m.getSenderId();
            hub.sendTo(other, type, dto(m, other));
        } else if (m.getChannelId() != null) {
            GroupChannel channel = groupChannelRepository.findById(m.getChannelId()).orElse(null);
            if (channel != null) {
                groupMemberRepository.findByGroupId(channel.getGroupId()).stream()
                        .map(GroupMember::getUserId)
                        .filter(id -> !id.equals(myId))
                        .forEach(memberId -> hub.sendTo(memberId, type, dto(m, memberId)));
            }
        }
    }

    // ---------- Реакции ----------

    @PostMapping("/{messageId}/reactions")
    public ResponseEntity<?> toggleReaction(@PathVariable Long messageId, @RequestBody ReactionRequest req) {
        Long myId = me();
        if (!AllowedReactions.isAllowed(req.emoji())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Недопустимая реакция"));
        }
        Optional<Message> mOpt = messageRepository.findById(messageId);
        if (mOpt.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Сообщение не найдено"));
        Message m = mOpt.get();

        // проверка доступа: либо личный чат с участием пользователя, либо участник группы канала
        if (m.getReceiverId() != null) {
            if (!m.getSenderId().equals(myId) && !m.getReceiverId().equals(myId)) {
                return ResponseEntity.status(403).body(Map.of("error", "Нет доступа"));
            }
        } else if (m.getChannelId() != null) {
            GroupChannel channel = groupChannelRepository.findById(m.getChannelId()).orElse(null);
            if (channel == null || !groupMemberRepository.existsByGroupIdAndUserId(channel.getGroupId(), myId)) {
                return ResponseEntity.status(403).body(Map.of("error", "Нет доступа"));
            }
        }

        // Разрешена только ОДНА реакция от пользователя на сообщение: если уже стоит
        // какая-то реакция — она снимается, и (если эмодзи было другим) ставится новая.
        List<Reaction> myExisting = reactionRepository.findByMessageId(messageId).stream()
                .filter(r -> r.getUserId().equals(myId))
                .toList();
        boolean hadSameEmoji = myExisting.stream().anyMatch(r -> r.getEmoji().equals(req.emoji()));
        reactionRepository.deleteAll(myExisting);

        if (!hadSameEmoji) {
            Reaction r = new Reaction();
            r.setMessageId(messageId);
            r.setUserId(myId);
            r.setEmoji(req.emoji());
            reactionRepository.save(r);
        }

        Map<String, Object> actorDto = dto(m, myId);
        broadcastPerViewerUpdate(m, "message_reaction_updated");
        return ResponseEntity.ok(actorDto);
    }
}
