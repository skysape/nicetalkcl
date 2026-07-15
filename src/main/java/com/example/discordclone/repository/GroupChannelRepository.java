package com.example.discordclone.repository;

import com.example.discordclone.model.GroupChannel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface GroupChannelRepository extends JpaRepository<GroupChannel, Long> {
    List<GroupChannel> findByGroupId(Long groupId);
    List<GroupChannel> findByGroupIdOrderByPositionAsc(Long groupId);
    long countByGroupIdAndType(Long groupId, GroupChannel.Type type);
}
