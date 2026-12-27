package com.tomato.live.common;

import com.tomato.live.auth.Role;
import com.tomato.live.auth.User;
import com.tomato.live.auth.UserRepository;
import com.tomato.live.config.AppProperties;
import com.tomato.live.dispatch.RiderProfile;
import com.tomato.live.dispatch.RiderProfileRepository;
import com.tomato.live.location.LocationStore;
import com.tomato.live.location.RiderLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Seeds clearly labeled demo accounts (never used in production when SEED_DEMO_USERS=false).
 */
@Component
public class SeedDataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedDataInitializer.class);

    private final AppProperties properties;
    private final UserRepository userRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final LocationStore locationStore;
    private final PasswordEncoder passwordEncoder;

    public SeedDataInitializer(AppProperties properties,
                               UserRepository userRepository,
                               RiderProfileRepository riderProfileRepository,
                               LocationStore locationStore,
                               PasswordEncoder passwordEncoder) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.locationStore = locationStore;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.getSeed().isDemoUsers()) return;

        seedUser("cust_demo_1", "customer@tomato.demo", "Demo Customer", "DemoPass123!", Role.CUSTOMER, 12.9780, 77.6010);
        seedUser("rest_demo_1", "restaurant@tomato.demo", "Tomato Spice Kitchen", "DemoPass123!", Role.RESTAURANT, 12.9716, 77.5946);
        seedUser("rider_demo_1", "rider@tomato.demo", "Demo Rider", "DemoPass123!", Role.RIDER, 12.9722, 77.5952);
        seedUser("admin_demo_1", "admin@tomato.demo", "Demo Admin", "DemoPass123!", Role.ADMIN, 12.9716, 77.5946);

        if (riderProfileRepository.findById("rider_demo_1").isEmpty()) {
            RiderProfile rp = new RiderProfile("rider_demo_1", 2);
            rp.setOnline(true);
            rp.setLastPingAt(Instant.now());
            rp.setLastLat(12.9722);
            rp.setLastLng(77.5952);
            riderProfileRepository.save(rp);
        }
        locationStore.upsert(new RiderLocation("rider_demo_1", 12.9722, 77.5952, 0.0, 22.0, Instant.now()));

        log.info("Demo accounts ready (customer/restaurant/rider/admin @tomato.demo)");
    }

    private void seedUser(String id, String email, String name, String password, Role role, double lat, double lng) {
        if (!userRepository.existsByEmail(email)) {
            userRepository.save(new User(id, email, name, passwordEncoder.encode(password), role, lat, lng));
        }
    }
}
