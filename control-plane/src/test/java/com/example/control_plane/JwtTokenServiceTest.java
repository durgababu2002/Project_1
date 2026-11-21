package com.example.control_plane;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;

import static org.assertj.core.api.Assertions.assertThat;

class JwtTokenServiceTest {

    @Test
    void generatesAndDecodesHs256JwtWithRolesClaim() {
        SecretKey key = JwtTokenService.createSecretKey("test-jwt-secret-key-for-unit-tests-2026");
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();

        JwtTokenService service = new JwtTokenService(encoder, decoder, 3600L);
        String token = service.generateToken("alice", "ENGINEER");
        Jwt decoded = service.decode(token);

        assertThat(decoded.getSubject()).isEqualTo("alice");
        assertThat(decoded.getIssuer().toString()).isEqualTo("https://resilience-control-plane.local");
        assertThat(decoded.getClaimAsStringList("roles")).containsExactly("ENGINEER");
        assertThat(service.getExpirationSeconds()).isEqualTo(3600L);
    }
}
