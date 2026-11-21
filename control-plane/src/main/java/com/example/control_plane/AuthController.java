package com.example.control_plane;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Stateless JWT authentication endpoints for the Control Plane dashboard and
 * API clients.
 */
@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = "*")
public class AuthController {

    public record LoginRequest(
            @NotBlank(message = "username is required") String username,
            @NotBlank(message = "password is required") String password) {
    }

    public record RegisterRequest(
            @NotBlank(message = "username is required")
            @Size(min = 3, max = 50, message = "username must be 3-50 characters")
            String username,
            @NotBlank(message = "password is required")
            @Size(min = 6, max = 100, message = "password must be at least 6 characters")
            String password,
            String role) {
    }

    public record AuthResponse(
            String token,
            String username,
            String role,
            long expiresInSeconds) {
    }

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;

    public AuthController(
            AppUserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        AppUser user = userRepository.findByUsername(request.username().trim())
                .orElseThrow(() -> new BadCredentialsException("Invalid username or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BadCredentialsException("Invalid username or password");
        }

        String token = jwtTokenService.generateToken(user.getUsername(), user.getRole());
        return ResponseEntity.ok(new AuthResponse(
                token, user.getUsername(), user.getRole(), jwtTokenService.getExpirationSeconds()));
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        String username = request.username().trim();
        if (userRepository.existsByUsername(username)) {
            throw new IllegalArgumentException("Username already exists: " + username);
        }

        String role = normalizeRole(request.role());
        AppUser user = new AppUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(role);
        user.setCreatedAt(System.currentTimeMillis());
        userRepository.save(user);

        String token = jwtTokenService.generateToken(user.getUsername(), user.getRole());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new AuthResponse(token, user.getUsername(), user.getRole(), jwtTokenService.getExpirationSeconds()));
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(Authentication authentication) {
        List<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
        return ResponseEntity.ok(Map.of(
                "username", authentication.getName(),
                "roles", roles));
    }

    private static String normalizeRole(String requested) {
        if (requested == null || requested.isBlank()) {
            return "VIEWER";
        }
        String upper = requested.trim().toUpperCase();
        if ("VIEWER".equals(upper) || "ENGINEER".equals(upper)) {
            return upper;
        }
        throw new IllegalArgumentException("Unsupported role (must be VIEWER or ENGINEER): " + requested);
    }
}
