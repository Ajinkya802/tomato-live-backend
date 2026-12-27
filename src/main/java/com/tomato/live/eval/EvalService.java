package com.tomato.live.eval;

import com.tomato.live.auth.JwtService;
import com.tomato.live.auth.Role;
import com.tomato.live.auth.User;
import com.tomato.live.auth.UserRepository;
import com.tomato.live.common.ApiException;
import com.tomato.live.config.AppProperties;
import com.tomato.live.dispatch.RiderProfile;
import com.tomato.live.dispatch.RiderProfileRepository;
import com.tomato.live.location.LocationStore;
import com.tomato.live.location.RiderLocation;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class EvalService {

    private static final double DEFAULT_LAT = 12.9716;
    private static final double DEFAULT_LNG = 77.5946;

    private final AppProperties properties;
    private final UserRepository userRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final LocationStore locationStore;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public EvalService(AppProperties properties,
                       UserRepository userRepository,
                       RiderProfileRepository riderProfileRepository,
                       LocationStore locationStore,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.locationStore = locationStore;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public EvalDtos.CreateActorsResponse createActors(EvalDtos.CreateActorsRequest req) {
        if (!properties.getEval().isEnabled()) {
            throw ApiException.forbidden("EVAL_DISABLED",
                    "Eval actor harness is disabled. Set EVAL_ENABLED=true to enable.");
        }

        double baseLat = req.near() != null ? req.near().lat() : DEFAULT_LAT;
        double baseLng = req.near() != null ? req.near().lng() : DEFAULT_LNG;
        int capacity = (req.riderCapacity() != null && req.riderCapacity() > 0) ? req.riderCapacity() : 2;
        String batch = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
        Instant now = Instant.now();

        List<EvalDtos.RiderActor> riders = new ArrayList<>();
        for (int i = 0; i < req.riders(); i++) {
            String id = "rider_eval_" + batch + "_" + i;
            String email = id + "@eval.tomato.local";
            // Small jitter within ~300m of `near`
            double lat = baseLat + ((i % 7) - 3) * 0.0008;
            double lng = baseLng + (((i / 7) % 7) - 3) * 0.0008;

            userRepository.save(new User(id, email, "Eval Rider " + i, dummyHash, Role.RIDER, lat, lng));

            RiderProfile profile = new RiderProfile(id, capacity);
            profile.setOnline(true);
            profile.setLastPingAt(now);
            profile.setLastLat(lat);
            profile.setLastLng(lng);
            riderProfileRepository.save(profile);

            locationStore.upsert(new RiderLocation(id, lat, lng, 0.0, 22.0, now));

            String token = jwtService.generateToken(id, email, Role.RIDER);
            riders.add(new EvalDtos.RiderActor(id, token, capacity));
        }

        List<EvalDtos.BasicActor> restaurants = new ArrayList<>();
        for (int i = 0; i < req.restaurants(); i++) {
            String id = "rest_eval_" + batch + "_" + i;
            String email = id + "@eval.tomato.local";
            double lat = baseLat + ((i % 5) - 2) * 0.0005;
            double lng = baseLng + (((i / 5) % 5) - 2) * 0.0005;
            userRepository.save(new User(id, email, "Eval Restaurant " + i, dummyHash, Role.RESTAURANT, lat, lng));
            String token = jwtService.generateToken(id, email, Role.RESTAURANT);
            restaurants.add(new EvalDtos.BasicActor(id, token));
        }

        List<EvalDtos.BasicActor> customers = new ArrayList<>();
        for (int i = 0; i < req.customers(); i++) {
            String id = "cust_eval_" + batch + "_" + i;
            String email = id + "@eval.tomato.local";
            double lat = baseLat + 0.01 + ((i % 5) - 2) * 0.0007;
            double lng = baseLng + 0.01 + (((i / 5) % 5) - 2) * 0.0007;
            userRepository.save(new User(id, email, "Eval Customer " + i, dummyHash, Role.CUSTOMER, lat, lng));
            String token = jwtService.generateToken(id, email, Role.CUSTOMER);
            customers.add(new EvalDtos.BasicActor(id, token));
        }

        return new EvalDtos.CreateActorsResponse(riders, restaurants, customers);
    }
}
