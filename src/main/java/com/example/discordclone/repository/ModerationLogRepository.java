package com.example.discordclone.repository;

import com.example.discordclone.model.ModerationLogEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ModerationLogRepository extends JpaRepository<ModerationLogEntry, Long> {
    List<ModerationLogEntry> findTop200ByOrderByCreatedAtDesc();
}
