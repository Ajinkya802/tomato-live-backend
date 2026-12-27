package com.tomato.live;

import com.tomato.live.auth.AuthenticatedUser;
import com.tomato.live.auth.Role;
import com.tomato.live.common.ApiException;
import com.tomato.live.dispatch.*;
import com.tomato.live.location.LocationStore;
import com.tomato.live.location.RiderLocation;
import com.tomato.live.order.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G1: Integration tests verifying zero double assignment, capacity enforcement,
 * and expired offer rejection under concurrent accept attempts.
 */
@SpringBootTest
@ActiveProfiles("test")
class DispatchConcurrencyIntegrationTest {

    @Autowired private OrderRepository orderRepository;
    @Autowired private RiderProfileRepository riderProfileRepository;
    @Autowired private DispatchOfferRepository offerRepository;
    @Autowired private DispatchService dispatchService;
    @Autowired private LocationStore locationStore;

    @Test
    void parallelAcceptsForSameOrderAssignExactlyOneRider() throws Exception {
        String orderId = createReadyOrder(12.9716, 77.5946);

        int contenders = 10;
        List<DispatchOffer> offers = new ArrayList<>();
        List<AuthenticatedUser> callers = new ArrayList<>();

        for (int i = 0; i < contenders; i++) {
            String rid = "race_rider_" + UUID.randomUUID().toString().substring(0, 8);
            RiderProfile rp = new RiderProfile(rid, 2);
            rp.setOnline(true);
            rp.setLastPingAt(Instant.now());
            riderProfileRepository.save(rp);
            locationStore.upsert(new RiderLocation(rid, 12.9718, 77.5948, 0.0, 20.0, Instant.now()));

            DispatchOffer offer = new DispatchOffer(
                    orderId, rid, 0.2, 1.0, false, i + 1, Instant.now().plusSeconds(30));
            offers.add(offerRepository.save(offer));
            callers.add(new AuthenticatedUser(rid, rid + "@test.local", Role.RIDER));
        }

        ExecutorService pool = Executors.newFixedThreadPool(contenders);
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger conflicts = new AtomicInteger(0);

        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < contenders; i++) {
            DispatchOffer offer = offers.get(i);
            AuthenticatedUser caller = callers.get(i);
            futures.add(pool.submit(() -> {
                try {
                    startGate.await();
                    dispatchService.acceptOffer(caller.id(), offer.getId(), caller);
                    successes.incrementAndGet();
                } catch (ApiException ex) {
                    if (ex.getStatus().value() == 409) {
                        conflicts.incrementAndGet();
                    } else {
                        throw ex;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }

        startGate.countDown();
        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(1, successes.get(), "Exactly ONE rider must win the order");
        assertEquals(contenders - 1, conflicts.get(), "All other contenders must receive 409 conflict");

        Order reloaded = orderRepository.findById(orderId).orElseThrow();
        assertNotNull(reloaded.getRiderId());
    }

    @Test
    void riderCannotExceedConfiguredCapacityUnderParallelAccepts() throws Exception {
        String riderId = "cap_rider_" + UUID.randomUUID().toString().substring(0, 8);
        int capacity = 2;
        RiderProfile rp = new RiderProfile(riderId, capacity);
        rp.setOnline(true);
        rp.setLastPingAt(Instant.now());
        riderProfileRepository.save(rp);
        AuthenticatedUser caller = new AuthenticatedUser(riderId, riderId + "@test.local", Role.RIDER);

        int offeredOrders = 6;
        List<DispatchOffer> offers = new ArrayList<>();
        for (int i = 0; i < offeredOrders; i++) {
            String orderId = createReadyOrder(12.9716, 77.5946);
            DispatchOffer offer = new DispatchOffer(
                    orderId, riderId, 0.3, 1.0, false, 1, Instant.now().plusSeconds(30));
            offers.add(offerRepository.save(offer));
        }

        ExecutorService pool = Executors.newFixedThreadPool(offeredOrders);
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger conflicts = new AtomicInteger(0);

        List<Future<?>> futures = new ArrayList<>();
        for (DispatchOffer offer : offers) {
            futures.add(pool.submit(() -> {
                try {
                    gate.await();
                    dispatchService.acceptOffer(riderId, offer.getId(), caller);
                    successes.incrementAndGet();
                } catch (ApiException ex) {
                    if (ex.getStatus().value() == 409) {
                        conflicts.incrementAndGet();
                    } else {
                        throw ex;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }

        gate.countDown();
        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(capacity, successes.get(), "Rider must never accept more orders than capacity");
        assertEquals(offeredOrders - capacity, conflicts.get());

        RiderProfile reloaded = riderProfileRepository.findById(riderId).orElseThrow();
        assertEquals(capacity, reloaded.getActiveOrders());
    }

    @Test
    void acceptingExpiredOfferIsRejectedAndMarkedExpired() {
        String orderId = createReadyOrder(12.9716, 77.5946);
        String riderId = "exp_rider_" + UUID.randomUUID().toString().substring(0, 8);
        RiderProfile rp = new RiderProfile(riderId, 2);
        rp.setOnline(true);
        rp.setLastPingAt(Instant.now());
        riderProfileRepository.save(rp);

        DispatchOffer expired = new DispatchOffer(
                orderId, riderId, 0.5, 1.0, false, 1, Instant.now().minusSeconds(5));
        expired = offerRepository.save(expired);

        String offerId = expired.getId();
        AuthenticatedUser caller = new AuthenticatedUser(riderId, riderId + "@test.local", Role.RIDER);
        ApiException ex = assertThrows(ApiException.class, () ->
                dispatchService.acceptOffer(riderId, offerId, caller));
        assertEquals("OFFER_EXPIRED", ex.getCode());

        DispatchOffer reloadedOffer = offerRepository.findById(offerId).orElseThrow();
        assertEquals(OfferStatus.EXPIRED, reloadedOffer.getStatus());

        Order reloadedOrder = orderRepository.findById(orderId).orElseThrow();
        assertNull(reloadedOrder.getRiderId());
    }

    private String createReadyOrder(double lat, double lng) {
        Order o = Order.create(
                "cust_" + UUID.randomUUID().toString().substring(0, 8),
                "rest_" + UUID.randomUUID().toString().substring(0, 8),
                new BigDecimal("199.00"),
                "[]",
                "idem-" + UUID.randomUUID(),
                "hash-" + UUID.randomUUID(),
                lat, lng, lat + 0.01, lng + 0.01,
                "123 Test St", null
        );
        o.setPaymentStatus(PaymentStatus.SUCCEEDED);
        o.setStatus(OrderStatus.READY);
        o.setAcceptedAt(Instant.now().minusSeconds(60));
        o.setReadyAt(Instant.now());
        return orderRepository.saveAndFlush(o).getId();
    }
}
