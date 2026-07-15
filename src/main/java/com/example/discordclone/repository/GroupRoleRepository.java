package com.example.discordclone.repository;

import com.example.discordclone.model.GroupRole;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface GroupRoleRepository extends JpaRepository<GroupRole, Long> {
    List<GroupRole> findByGroupId(Long groupId);
    long countByGroupId(Long groupId);
}
