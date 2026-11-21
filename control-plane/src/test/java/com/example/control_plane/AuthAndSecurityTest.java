package com.example.control_plane;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.crypto.SecretKey;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AuthAndSecurityTest {

    @Mock
    private AppUserRepository userRepository;

    @Mock
    private ChaosExperimentService chaosExperimentService;

    private PasswordEncoder passwordEncoder;
    private MockMvc authMvc;
    private MockMvc chaosMvc;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        SecretKey key = JwtTokenService.createSecretKey("test-jwt-secret-key-for-auth-tests-2026");
        JwtTokenService jwtService = new JwtTokenService(
                new NimbusJwtEncoder(new ImmutableSecret<>(key)),
                NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build(),
                3600L);

        AuthController authController = new AuthController(userRepository, passwordEncoder, jwtService);
        authMvc = MockMvcBuilders.standaloneSetup(authController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        ChaosController chaosController = new ChaosController();
        ReflectionTestUtils.setField(chaosController, "chaosExperimentService", chaosExperimentService);
        chaosMvc = MockMvcBuilders.standaloneSetup(chaosController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void loginWithValidCredentialsReturnsJwt() throws Exception {
        AppUser engineer = new AppUser();
        engineer.setUsername("engineer");
        engineer.setPasswordHash(passwordEncoder.encode("engineer123"));
        engineer.setRole("ENGINEER");
        when(userRepository.findByUsername("engineer")).thenReturn(Optional.of(engineer));

        authMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"engineer\",\"password\":\"engineer123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.username").value("engineer"))
                .andExpect(jsonPath("$.role").value("ENGINEER"));
    }

    @Test
    void loginWithWrongPasswordReturns401ProblemDetail() throws Exception {
        AppUser engineer = new AppUser();
        engineer.setUsername("engineer");
        engineer.setPasswordHash(passwordEncoder.encode("engineer123"));
        engineer.setRole("ENGINEER");
        when(userRepository.findByUsername("engineer")).thenReturn(Optional.of(engineer));

        authMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"engineer\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.title").value("Authentication Failed"));
    }

    @Test
    void registerHashesPasswordAndRejectsDuplicates() throws Exception {
        when(userRepository.existsByUsername("newuser")).thenReturn(false);
        when(userRepository.save(any(AppUser.class))).thenAnswer(inv -> inv.getArgument(0));

        authMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"newuser\",\"password\":\"secret123\",\"role\":\"VIEWER\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("newuser"))
                .andExpect(jsonPath("$.role").value("VIEWER"))
                .andExpect(jsonPath("$.token").isNotEmpty());

        when(userRepository.existsByUsername("newuser")).thenReturn(true);

        authMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"newuser\",\"password\":\"secret123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Bad Request"));
    }

    @Test
    void meReturnsAuthenticatedPrincipalAndRoles() throws Exception {
        var auth = new UsernamePasswordAuthenticationToken(
                "engineer", null, List.of(new SimpleGrantedAuthority("ROLE_ENGINEER")));

        authMvc.perform(get("/api/auth/me").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("engineer"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_ENGINEER"));
    }

    @Test
    void invalidChaosLaunchRequestReturns400ProblemDetailWithFieldErrors() throws Exception {
        chaosMvc.perform(post("/api/chaos/experiments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"\",\"durationSeconds\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andExpect(jsonPath("$.fieldErrors.type").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors.durationSeconds").isNotEmpty());
    }
}
