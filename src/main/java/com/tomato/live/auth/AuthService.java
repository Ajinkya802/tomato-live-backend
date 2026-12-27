package com.tomato.live.auth;

import com.tomato.live.common.ApiException;
import com.tomato.live.dispatch.RiderProfile;
import com.tomato.live.dispatch.RiderProfileRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository,
                       RiderProfileRepository riderProfileRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService) {
        this.userRepository = userRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthDtos.AuthResponse register(AuthDtos.RegisterRequest req) {
        String email = req.email().trim().toLowerCase();
        if (userRepository.existsByEmail(email)) {
            throw ApiException.conflict("EMAIL_EXISTS", "An account with this email already exists");
        }
        String id = switch (req.role()) {
            case CUSTOMER -> "cust_" + shortId();
            case RESTAURANT -> "rest_" + shortId();
            case RIDER -> "rider_" + shortId();
            case ADMIN -> "admin_" + shortId();
        };
        User user = new User(
                id,
                email,
                req.name().trim(),
                passwordEncoder.encode(req.password()),
                req.role(),
                req.lat(),
                req.lng()
        );
        userRepository.save(user);

        if (req.role() == Role.RIDER) {
            int capacity = (req.capacity() != null && req.capacity() > 0 && req.capacity() <= 5) ? req.capacity() : 2;
            riderProfileRepository.save(new RiderProfile(user.getId(), capacity));
        }

        String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole());
        return new AuthDtos.AuthResponse(
                token,
                "Bearer",
                jwtService.getExpirationSeconds(),
                toDto(user)
        );
    }

    @Transactional(readOnly = true)
    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest req) {
        String email = req.email().trim().toLowerCase();
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password"));
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }
        String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole());
        return new AuthDtos.AuthResponse(
                token,
                "Bearer",
                jwtService.getExpirationSeconds(),
                toDto(user)
        );
    }

    @Transactional(readOnly = true)
    public AuthDtos.UserDto me(AuthenticatedUser authUser) {
        User user = userRepository.findById(authUser.id())
                .orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "User not found"));
        return toDto(user);
    }

    public static AuthDtos.UserDto toDto(User u) {
        return new AuthDtos.UserDto(u.getId(), u.getEmail(), u.getName(), u.getRole(), u.getDefaultLat(), u.getDefaultLng());
    }

    private String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
