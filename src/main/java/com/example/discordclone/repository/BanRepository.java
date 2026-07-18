package com.example.discordclone.repository;

import com.example.discordclone.model.Ban;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface BanRepository extends JpaRepository<Ban, Long> {
    List<Ban> findByIpAddressAndRevokedFalseAndExpiresAtAfter(String ipAddress, Instant now);
    List<Ban> findAllByOrderByBannedAtDesc();
    List<Ban> findByRevokedFalseAndExpiresAtAfterOrderByBannedAtDesc(Instant now);
}
