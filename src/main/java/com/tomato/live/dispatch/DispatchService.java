package com.tomato.live.dispatch;

import com.tomato.live.auth.AuthenticatedUser;
import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.LocationStore;
import com.tomato.live.location.RiderLocation;
import com.tomato.live.order.*;
import com.tomato.live.tracking.EtaService;
import com.tomato.live.tracking.TrackingHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final OrderRepository orderRepository;
    private final OrderEventRepository orderEventRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final DispatchOfferRepository offerRepository;
    private final LocationStore locationStore;
    private final DispatchQueue dispatchQueue;
    private final SurgePricingService surgePricingService;
    private final EtaService etaService;
    private final TrackingHub trackingHub;
    private final AppProperties properties;
    private final TransactionTemplate txTemplate;

    public DispatchService(OrderRepository orderRepository,
                           OrderEventRepository orderEventRepository,
                           RiderProfileRepository riderProfileRepository,
                           DispatchOfferRepository offerRepository,
                           LocationStore locationStore,
                           DispatchQueue dispatchQueue,
                           SurgePricingService surgePricingService,
                           EtaService etaService,
                           TrackingHub trackingHub,
                           AppProperties properties,
                           PlatformTransactionManager txManager) {
        this.orderRepository = orderRepository;
        this.orderEventRepository = orderEventRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.offerRepository = offerRepository;
        this.locationStore = locationStore;
        this.dispatchQueue = dispatchQueue;
        this.surgePricingService = surgePricingService;
        this.etaService = etaService;
        this.trackingHub = trackingHub;
        this.properties = properties;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    public void enqueueAfterCommit(String orderId, String reason) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchQueue.enqueue(DispatchTask.of(orderId, reason));
                }
            });
        } else {
            dispatchQueue.enqueue(DispatchTask.of(orderId, reason));
        }
    }

    public void enqueueNow(String orderId, String reason) {
        dispatchQueue.enqueue(DispatchTask.of(orderId, reason));
    }

    /**
     * Executed exclusively by async DispatchWorker threads — never inside an HTTP request.
     * Offers the READY unassigned order to the best eligible online rider within radius.
     */
    @Transactional
    public Optional<DispatchOffer> dispatchOrder(String orderId) {
        Optional<Order> maybeOrder = orderRepository.findByIdForUpdate(orderId);
        if (maybeOrder.isEmpty()) {
            return Optional.empty();
        }
        Order order = maybeOrder.get();
        if (order.getStatus() != OrderStatus.READY || order.getRiderId() != null) {
            return Optional.empty();
        }

        Instant now = Instant.now();
        if (offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(orderId, OfferStatus.PENDING, now)) {
            return Optional.empty(); // Valid pending offer already exists
        }

        List<DispatchOffer> history = offerRepository.findByOrderIdOrderByCreatedAtAsc(orderId);
        Set<String> previouslyOffered = history.stream()
                .map(DispatchOffer::getRiderId)
                .collect(Collectors.toSet());

        Instant onlineCutoff = now.minusSeconds(properties.getLocation().getOfflineThresholdSeconds());
        double baseRadius = properties.getDispatch().getRadiusKm();
        int attemptNum = order.getDispatchAttempts() + 1;
        // Gently expand search radius if earlier attempts timed out or found nobody
        double searchRadius = attemptNum > 2 ? baseRadius * 2.0 : baseRadius;

        List<LocationStore.NearbyRider> nearby = locationStore.findNearby(
                order.getPickupLat(), order.getPickupLng(), searchRadius, onlineCutoff);

        if (nearby.isEmpty()) {
            log.debug("No online riders within {} km for order {}", searchRadius, orderId);
            return Optional.empty();
        }

        double surge = surgePricingService.currentMultiplier();
        Candidate best = selectBestCandidate(order, nearby, previouslyOffered, false, now);
        if (best == null && !previouslyOffered.isEmpty() && attemptNum <= properties.getDispatch().getMaxAttempts()) {
            // Allow retrying riders once all unique nearby candidates were exhausted
            best = selectBestCandidate(order, nearby, Set.of(), true, now);
        }

        if (best == null) {
            log.debug("No eligible free rider with capacity for order {}", orderId);
            return Optional.empty();
        }

        Instant expiresAt = now.plusSeconds(properties.getDispatch().getOfferTimeoutSeconds());
        DispatchOffer offer = new DispatchOffer(
                orderId,
                best.rider.getRiderId(),
                GeoUtils.roundKm(best.distanceKm),
                surge,
                best.batched,
                attemptNum,
                expiresAt
        );
        offerRepository.save(offer);

        order.setDispatchAttempts(attemptNum);
        order.setSurgeMultiplier(surge);
        order.touch();
        orderRepository.save(order);

        orderEventRepository.save(new OrderEvent(
                orderId,
                "OFFER_CREATED",
                order.getStatus().name(),
                order.getStatus().name(),
                best.rider.getRiderId(),
                "DISPATCH_WORKER",
                String.format("Offered to %s (dist=%.2fkm, batched=%s, surge=%.2fx, attempt=%d)",
                        best.rider.getRiderId(), best.distanceKm, best.batched, surge, attemptNum)
        ));

        afterCommitPublish(orderId, "offer", Map.of(
                "offer_id", offer.getId(),
                "rider_id", offer.getRiderId(),
                "distance_km", offer.getDistanceKm(),
                "surge_multiplier", offer.getSurgeMultiplier(),
                "batched", offer.isBatched(),
                "attempt_number", offer.getAttemptNumber(),
                "expires_at", offer.getExpiresAt().toString()
        ));

        log.info("Dispatched order {} -> offer {} to rider {} (dist={}km, batched={}, surge={}x)",
                orderId, offer.getId(), best.rider.getRiderId(), offer.getDistanceKm(), offer.isBatched(), surge);
        return Optional.of(offer);
    }

    /**
     * Race-safe offer acceptance using deterministic pessimistic row locks:
     *   1) Lock Order row
     *   2) Lock RiderProfile row
     *   3) Lock DispatchOffer row
     * Guarantees zero double assignment, zero rider capacity overflow, and instant
     * non-deadlocking expiry persistence when a rider accepts after the timeout.
     */
    public OfferDtos.AcceptOfferResponse acceptOffer(String riderId, String offerId, AuthenticatedUser caller) {
        if (!caller.isAdmin() && (!caller.isRider() || !caller.id().equals(riderId))) {
            throw ApiException.forbidden("FORBIDDEN", "Only the target rider or an admin can accept this offer");
        }

        // Scalar projection lookup so DispatchOffer is NOT cached in the Hibernate L1 session
        // before we acquire locks in canonical order (prevents stale @Version conflict after winning tx cancels sibling offers).
        DispatchOfferRepository.OfferKey key = offerRepository.findOfferKeyById(offerId)
                .orElseThrow(() -> ApiException.notFound("OFFER_NOT_FOUND", "Offer not found: " + offerId));
        if (!key.riderId().equals(riderId)) {
            throw ApiException.forbidden("OFFER_OWNER_MISMATCH", "This offer does not belong to rider " + riderId);
        }

        String orderId = key.orderId();
        java.util.concurrent.atomic.AtomicReference<ApiException> deferredExpiryError =
                new java.util.concurrent.atomic.AtomicReference<>();

        OfferDtos.AcceptOfferResponse response = txTemplate.execute(status -> {
            // Canonical lock acquisition order: Order -> RiderProfile -> DispatchOffer
            Order order = orderRepository.findByIdForUpdate(orderId)
                    .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));
            RiderProfile rider = riderProfileRepository.findByIdForUpdate(riderId)
                    .orElseThrow(() -> ApiException.notFound("RIDER_NOT_FOUND", "Rider profile not found: " + riderId));
            DispatchOffer offer = offerRepository.findByIdForUpdate(offerId)
                    .orElseThrow(() -> ApiException.notFound("OFFER_NOT_FOUND", "Offer not found: " + offerId));

            Instant now = Instant.now();

            if (offer.getStatus() == OfferStatus.EXPIRED) {
                throw ApiException.conflict("OFFER_EXPIRED", "Offer " + offerId + " has already expired");
            }
            if (offer.getStatus() == OfferStatus.CANCELLED || offer.getStatus() == OfferStatus.REJECTED) {
                throw ApiException.conflict("OFFER_NO_LONGER_AVAILABLE",
                        "Offer " + offerId + " is " + offer.getStatus());
            }
            if (offer.getStatus() == OfferStatus.ACCEPTED) {
                throw ApiException.conflict("OFFER_ALREADY_ACCEPTED", "Offer " + offerId + " was already accepted");
            }
            if (offer.isExpiredAt(now)) {
                // Persist EXPIRED in this SAME transaction (no self-deadlock on locked row!),
                // commit cleanly, re-enqueue for the next nearest rider, then throw 409 outside tx.
                offer.setStatus(OfferStatus.EXPIRED);
                offer.setRespondedAt(now);
                offerRepository.save(offer);
                orderEventRepository.save(new OrderEvent(
                        orderId,
                        "OFFER_EXPIRED",
                        OrderStatus.READY.name(),
                        OrderStatus.READY.name(),
                        offer.getRiderId(),
                        "SYSTEM",
                        "Rider attempted to accept expired offer " + offerId
                ));
                enqueueAfterCommit(orderId, "late_accept_expired");
                deferredExpiryError.set(ApiException.conflict("OFFER_EXPIRED",
                        "Offer " + offerId + " expired at " + offer.getExpiresAt()));
                return null;
            }
            if (order.getStatus() != OrderStatus.READY) {
                throw ApiException.conflict("ORDER_NOT_READY",
                        "Order " + orderId + " is no longer READY (status: " + order.getStatus() + ")");
            }
            if (order.getRiderId() != null) {
                throw ApiException.conflict("ORDER_ALREADY_ASSIGNED",
                        "Order " + orderId + " is already assigned to another rider");
            }
            if (!rider.hasCapacity()) {
                throw ApiException.conflict("RIDER_AT_CAPACITY",
                        "Rider " + riderId + " is already at max capacity (" + rider.getCapacity() + ")");
            }

            // Atomic assignment commit
            offer.setStatus(OfferStatus.ACCEPTED);
            offer.setRespondedAt(now);
            offerRepository.save(offer);

            order.setRiderId(riderId);
            order.setAssignedAt(now);
            order.setBatched(offer.isBatched());
            RiderLocation riderLoc = locationStore.get(riderId).orElse(null);
            int etaSeconds = etaService.estimateEtaSeconds(order, riderLoc);
            order.setEtaSeconds(etaSeconds);
            order.touch();
            orderRepository.save(order);

            rider.setActiveOrders(rider.getActiveOrders() + 1);
            rider.setOnline(true);
            rider.setLastPingAt(now);
            riderProfileRepository.save(rider);

            // Cancel any other pending offers for this order
            List<DispatchOffer> otherPending = offerRepository.findByOrderIdAndStatus(orderId, OfferStatus.PENDING);
            for (DispatchOffer other : otherPending) {
                if (!other.getId().equals(offerId)) {
                    other.setStatus(OfferStatus.CANCELLED);
                    other.setRespondedAt(now);
                    offerRepository.save(other);
                }
            }

            orderEventRepository.save(new OrderEvent(
                    orderId,
                    "RIDER_ASSIGNED",
                    order.getStatus().name(),
                    order.getStatus().name(),
                    riderId,
                    caller.role().name(),
                    String.format("Rider %s accepted offer %s (batched=%s, active=%d/%d)",
                            riderId, offerId, offer.isBatched(), rider.getActiveOrders(), rider.getCapacity())
            ));

            afterCommitPublish(orderId, "status", Map.of(
                    "status", order.getStatus().name(),
                    "rider_id", riderId,
                    "batched", offer.isBatched(),
                    "eta_seconds", etaSeconds
            ));

            log.info("Order {} assigned to rider {} via offer {} (active {}/{})",
                    orderId, riderId, offerId, rider.getActiveOrders(), rider.getCapacity());

            return new OfferDtos.AcceptOfferResponse(
                    offer.getId(),
                    order.getId(),
                    riderId,
                    OfferStatus.ACCEPTED,
                    order.getStatus().name(),
                    offer.isBatched(),
                    rider.getActiveOrders(),
                    rider.getCapacity(),
                    etaSeconds
            );
        });

        if (deferredExpiryError.get() != null) {
            throw deferredExpiryError.get();
        }
        return response;
    }

    @Transactional(readOnly = true)
    public OfferDtos.RiderOffersResponse getPendingOffers(String riderId, AuthenticatedUser caller) {
        if (!caller.isAdmin() && (!caller.isRider() || !caller.id().equals(riderId))) {
            throw ApiException.forbidden("FORBIDDEN", "Only the rider or an admin can view these offers");
        }
        List<DispatchOffer> offers = offerRepository
                .findByRiderIdAndStatusAndExpiresAtAfterOrderByCreatedAtDesc(
                        riderId, OfferStatus.PENDING, Instant.now());
        List<OfferDtos.RiderOfferItem> items = offers.stream()
                .map(o -> new OfferDtos.RiderOfferItem(
                        o.getId(),
                        o.getOrderId(),
                        o.getStatus(),
                        o.getDistanceKm(),
                        o.getSurgeMultiplier(),
                        o.isBatched(),
                        o.getAttemptNumber(),
                        o.getExpiresAt()
                ))
                .toList();
        return new OfferDtos.RiderOffersResponse(items);
    }

    @Transactional
    public int expireTimedOutOffers() {
        Instant now = Instant.now();
        List<DispatchOffer> expired = offerRepository.findByStatusAndExpiresAtLessThanEqual(OfferStatus.PENDING, now);
        int count = 0;
        for (DispatchOffer offer : expired) {
            if (offer.getStatus() == OfferStatus.PENDING) {
                offer.setStatus(OfferStatus.EXPIRED);
                offer.setRespondedAt(now);
                offerRepository.save(offer);
                orderEventRepository.save(new OrderEvent(
                        offer.getOrderId(),
                        "OFFER_EXPIRED",
                        OrderStatus.READY.name(),
                        OrderStatus.READY.name(),
                        offer.getRiderId(),
                        "DISPATCH_SWEEPER",
                        "Offer " + offer.getId() + " timed out after " + properties.getDispatch().getOfferTimeoutSeconds() + "s; re-enqueueing"
                ));
                enqueueAfterCommit(offer.getOrderId(), "offer_expired");
                count++;
            }
        }
        return count;
    }

    @Transactional(readOnly = true)
    public int requeueUnassignedReadyOrders() {
        Instant now = Instant.now();
        List<Order> readyOrders = orderRepository.findByStatusIn(List.of(OrderStatus.READY));
        int count = 0;
        for (Order order : readyOrders) {
            if (order.getRiderId() != null) continue;
            if (offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(order.getId(), OfferStatus.PENDING, now)) {
                continue;
            }
            if (dispatchQueue.enqueue(DispatchTask.of(order.getId(), "ready_retry"))) {
                count++;
            }
        }
        return count;
    }

    /**
     * Releases a slot of rider capacity when an order completes or is cancelled after assignment.
     */
    @Transactional
    public void releaseRiderCapacity(String riderId) {
        if (riderId == null || riderId.isBlank()) return;
        riderProfileRepository.findByIdForUpdate(riderId).ifPresent(rider -> {
            rider.setActiveOrders(Math.max(0, rider.getActiveOrders() - 1));
            riderProfileRepository.save(rider);
        });
    }

    @Transactional
    public void cancelPendingOffersForOrder(String orderId) {
        Instant now = Instant.now();
        List<DispatchOffer> pending = offerRepository.findByOrderIdAndStatus(orderId, OfferStatus.PENDING);
        for (DispatchOffer offer : pending) {
            offer.setStatus(OfferStatus.CANCELLED);
            offer.setRespondedAt(now);
            offerRepository.save(offer);
        }
    }

    private Candidate selectBestCandidate(Order order,
                                          List<LocationStore.NearbyRider> nearby,
                                          Set<String> excluded,
                                          boolean ignoreExcluded,
                                          Instant now) {
        List<String> riderIds = nearby.stream()
                .map(n -> n.location().riderId())
                .filter(id -> ignoreExcluded || !excluded.contains(id))
                .toList();
        if (riderIds.isEmpty()) return null;

        Map<String, RiderProfile> profiles = riderProfileRepository.findAllById(riderIds).stream()
                .collect(Collectors.toMap(RiderProfile::getRiderId, r -> r));

        boolean batchingEnabled = properties.getDispatch().isBatchingEnabled();
        double pickupRadius = properties.getDispatch().getBatchingPickupRadiusKm();
        double dropoffRadius = properties.getDispatch().getBatchingDropoffRadiusKm();

        Candidate best = null;
        for (LocationStore.NearbyRider entry : nearby) {
            String rid = entry.location().riderId();
            if (!ignoreExcluded && excluded.contains(rid)) continue;
            RiderProfile profile = profiles.get(rid);
            if (profile == null || !profile.hasCapacity()) continue;

            // Avoid flooding the same rider with more pending offers than remaining capacity
            long pendingForRider = offerRepository.countByRiderIdAndStatusAndExpiresAtAfter(
                    rid, OfferStatus.PENDING, now);
            if (profile.getActiveOrders() + pendingForRider >= profile.getCapacity()) {
                continue;
            }

            boolean batched = false;
            double score = entry.distanceKm();

            if (profile.getActiveOrders() > 0) {
                if (!batchingEnabled) {
                    continue;
                }
                List<Order> active = orderRepository.findByRiderIdAndStatusIn(
                        rid, List.of(OrderStatus.READY, OrderStatus.PICKED_UP));
                boolean routeCompatible = active.stream().anyMatch(existing ->
                        GeoUtils.haversineKm(existing.getPickupLat(), existing.getPickupLng(),
                                order.getPickupLat(), order.getPickupLng()) <= pickupRadius
                                && GeoUtils.haversineKm(existing.getDropoffLat(), existing.getDropoffLng(),
                                order.getDropoffLat(), order.getDropoffLng()) <= dropoffRadius
                );
                if (routeCompatible) {
                    batched = true;
                    score -= 0.4; // Bonus for efficient 2-order route batching
                } else {
                    // Penalize non-corridor active orders so idle riders are preferred
                    score += 3.0;
                }
            }

            if (best == null || score < best.score) {
                best = new Candidate(profile, entry.distanceKm(), batched, score);
            }
        }
        return best;
    }

    private void afterCommitPublish(String orderId, String eventName, Map<String, Object> payload) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    trackingHub.publish(orderId, eventName, payload);
                }
            });
        } else {
            trackingHub.publish(orderId, eventName, payload);
        }
    }

    private record Candidate(RiderProfile rider, double distanceKm, boolean batched, double score) {}
}
