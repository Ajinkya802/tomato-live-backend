package com.tomato.live.dispatch;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RiderProfileRepository extends JpaRepository<RiderProfile, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RiderProfile r WHERE r.riderId = :riderId")
    Optional<RiderProfile> findByIdForUpdate(@Param("riderId") String riderId);

    List<RiderProfile> findByOnlineTrueAndLastPingAtBefore(Instant cutoff);

    long countByOnlineTrue();
}
