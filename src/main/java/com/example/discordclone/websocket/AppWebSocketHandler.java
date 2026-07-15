package com.example.discordclone.websocket;

import com.example.discordclone.model.GroupChannel;
import com.example.discordclone.model.GroupMember;
import com.example.discordclone.model.GroupRole;
import com.example.discordclone.repository.GroupChannelRepository;
import com.example.discordclone.repository.GroupMemberRepository;
import com.example.discordclone.repository.GroupRoleRepository;
import com.example.discordclone.security.TokenStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Единый WebSocket-канал на пользователя: /ws/voice
 * Обрабатывает:
 *  - сигналинг WebRTC для звонков 1-на-1: offer / answer / candidate / end
 *  - сигналинг WebRTC для звонков в голосовом канале группы (mesh): join_group_call / leave_group_call
 *    (звонок привязан к конкретному голосовому каналу channelId, а не ко всей группе)
 *  - модерацию голоса: force_mute / force_deafen (по правам роли участника)
 *  - через RealtimeHub этот же канал используется для пуш-уведомлений (заявки в друзья, сообщения и т.д.)
 */
@Component
public class AppWebSocketHandler extends TextWebSocketHandler {

    private final TokenStore tokenStore;
    private final RealtimeHub hub;
    private final GroupCallManager groupCallManager;
    private final GroupChannelRepository groupChannelRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final GroupRoleRepository groupRoleRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final Map<String, Long> sessionToUser = new ConcurrentHashMap<>();

    public AppWebSocketHandler(TokenStore tokenStore, RealtimeHub hub, GroupCallManager groupCallManager,
                                GroupChannelRepository groupChannelRepository, GroupMemberRepository groupMemberRepository,
                                GroupRoleRepository groupRoleRepository) {
        this.tokenStore = tokenStore;
        this.hub = hub;
        this.groupCallManager = groupCallManager;
        this.groupChannelRepository = groupChannelRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.groupRoleRepository = groupRoleRepository;
    }

    private Long extractUserId(WebSocketSession session) {
        URI uri = session.getUri();
        if (uri == null) return null;
        String query = uri.getQuery();
        if (query == null) return null;
        Matcher m = Pattern.compile("token=([^&]+)").matcher(query);
        if (m.find()) {
            return tokenStore.getUserId(m.group(1));
        }
        return null;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Long userId = extractUserId(session);
        if (userId == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE);
            return;
        }
        hub.register(userId, session);
        sessionToUser.put(session.getId(), userId);
    }

    private boolean isMemberOfChannelGroup(Long channelId, Long userId) {
        Optional<GroupChannel> chOpt = groupChannelRepository.findById(channelId);
        if (chOpt.isEmpty()) return false;
        return groupMemberRepository.existsByGroupIdAndUserId(chOpt.get().getGroupId(), userId);
    }

    private boolean hasChannelPermission(Long channelId, Long userId, java.util.function.Predicate<GroupRole> check) {
        Optional<GroupChannel> chOpt = groupChannelRepository.findById(channelId);
        if (chOpt.isEmpty()) return false;
        Long groupId = chOpt.get().getGroupId();
        Optional<GroupMember> mOpt = groupMemberRepository.findByGroupIdAndUserId(groupId, userId);
        if (mOpt.isEmpty() || mOpt.get().getRoleId() == null) return false;
        Optional<GroupRole> rOpt = groupRoleRepository.findById(mOpt.get().getRoleId());
        return rOpt.filter(check::test).isPresent();
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        Long fromUserId = sessionToUser.get(session.getId());
        if (fromUserId == null) return;

        JsonNode node = objectMapper.readTree(message.getPayload());
        String type = node.has("type") ? node.get("type").asText() : "";

        switch (type) {
            case "offer":
            case "answer":
            case "candidate":
            case "end": {
                if (!node.has("to")) return;
                long toUserId = node.get("to").asLong();
                ((ObjectNode) node).put("from", fromUserId);
                relayRaw(toUserId, node);
                break;
            }
            case "join_group_call": {
                Long channelId = node.get("channelId").asLong();
                if (!isMemberOfChannelGroup(channelId, fromUserId)) return;
                Set<Long> existing = groupCallManager.join(channelId, fromUserId);

                hub.sendTo(fromUserId, "group_call_joined", Map.of("channelId", channelId, "participants", existing));
                for (Long participantId : existing) {
                    hub.sendTo(participantId, "group_call_peer_joined", Map.of("channelId", channelId, "userId", fromUserId));
                }
                break;
            }
            case "leave_group_call": {
                Long channelId = node.get("channelId").asLong();
                Set<Long> remaining = groupCallManager.leave(channelId, fromUserId);
                for (Long participantId : remaining) {
                    hub.sendTo(participantId, "group_call_peer_left", Map.of("channelId", channelId, "userId", fromUserId));
                }
                break;
            }
            case "force_mute": {
                Long channelId = node.get("channelId").asLong();
                Long targetUserId = node.get("targetUserId").asLong();
                if (hasChannelPermission(channelId, fromUserId, GroupRole::isCanMuteMembers)) {
                    hub.sendTo(targetUserId, "you_were_muted", Map.of("channelId", channelId, "byUserId", fromUserId));
                }
                break;
            }
            case "force_deafen": {
                Long channelId = node.get("channelId").asLong();
                Long targetUserId = node.get("targetUserId").asLong();
                if (hasChannelPermission(channelId, fromUserId, GroupRole::isCanDeafenMembers)) {
                    hub.sendTo(targetUserId, "you_were_deafened", Map.of("channelId", channelId, "byUserId", fromUserId));
                }
                break;
            }
            default:
                // неизвестный тип сообщения — игнорируем
        }
    }

    private void relayRaw(long toUserId, JsonNode node) {
        WebSocketSession target = hub.getSession(toUserId);
        if (target == null || !target.isOpen()) return;
        try {
            target.sendMessage(new TextMessage(node.toString()));
        } catch (IOException ignored) {
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Long userId = sessionToUser.remove(session.getId());
        if (userId != null) {
            hub.unregister(userId, session);
            Map<Long, Set<Long>> affected = groupCallManager.leaveAll(userId);
            for (Map.Entry<Long, Set<Long>> e : affected.entrySet()) {
                for (Long participantId : e.getValue()) {
                    hub.sendTo(participantId, "group_call_peer_left", Map.of("channelId", e.getKey(), "userId", userId));
                }
            }
        }
    }
}
