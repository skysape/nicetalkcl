package com.example.discordclone.repository;

import com.example.discordclone.model.SiteMute;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SiteMuteRepository extends JpaRepository<SiteMute, Long> {
    List<SiteMute> findByTargetUserIdAndRevokedFalseAndExpiresAtAfter(Long userId, Instant now);
    Optional<SiteMute> findFirstByTargetUserIdAndRevokedFalseAndExpiresAtAfterOrderByMutedAtDesc(Long userId, Instant now);
}
