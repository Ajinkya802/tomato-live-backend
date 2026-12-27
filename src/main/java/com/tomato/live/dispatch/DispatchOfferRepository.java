package com.tomato.live.dispatch;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DispatchOffer o WHERE o.id = :id")
    Optional<DispatchOffer> findByIdForUpdate(@Param("id") String id);

    record OfferKey(String orderId, String riderId) {}

    @Query("SELECT new com.tomato.live.dispatch.DispatchOfferRepository$OfferKey(o.orderId, o.riderId) FROM DispatchOffer o WHERE o.id = :id")
    Optional<OfferKey> findOfferKeyById(@Param("id") String id);

    List<DispatchOffer> findByRiderIdAndStatusAndExpiresAtAfterOrderByCreatedAtDesc(
            String riderId, OfferStatus status, Instant now);

    List<DispatchOffer> findByOrderIdOrderByCreatedAtAsc(String orderId);

    List<DispatchOffer> findByOrderIdAndStatus(String orderId, OfferStatus status);

    List<DispatchOffer> findByStatusAndExpiresAtLessThanEqual(OfferStatus status, Instant now);

    boolean existsByOrderIdAndStatusAndExpiresAtAfter(String orderId, OfferStatus status, Instant now);

    long countByRiderIdAndStatusAndExpiresAtAfter(String riderId, OfferStatus status, Instant now);
}
