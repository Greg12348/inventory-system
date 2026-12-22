package com.libo.inventory.submission.security;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;

import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 真实签名和Decoder，校验签名、到期、issuer、audience和员工字段。 */
class EmployeeJwtValidationTest {
    private JwtEncoder encoder;
    private NimbusJwtDecoder decoder;

    @BeforeEach
    void setUp() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        var key = new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey((RSAPrivateKey) pair.getPrivate()).build();
        encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) pair.getPublic()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer("http://localhost:8085"),
                new EmployeeTokenValidator("submission-service")));
    }

    @Test
    void acceptsExpectedIdentity() {
        var jwt = decoder.decode(encode(claims()));
        assertEquals(1001L, CurrentEmployee.fromJwt(jwt).userId());
        assertTrue(CurrentEmployee.fromJwt(jwt).storeIds().contains(1L));
    }

    @Test
    void rejectsExpiredWrongIssuerWrongAudienceAndMissingIdentity() {
        assertThrows(JwtException.class, () -> decoder.decode(encode(claims().expiresAt(Instant.now().minusSeconds(120)))));
        assertThrows(JwtException.class, () -> decoder.decode(encode(claims().issuer("http://untrusted"))));
        assertThrows(JwtException.class, () -> decoder.decode(encode(claims().audience(List.of("another-service")))));
        assertThrows(JwtException.class, () -> decoder.decode(encode(claims().subject("not-an-employee-id"))));
        assertThrows(JwtException.class, () -> decoder.decode(encode(claims().claim("storeIds", List.of(-1)))));
        assertThrows(JwtException.class, () -> decoder.decode(encode(claims().claim("roles", "EMPLOYEE"))));
    }

    @Test
    void rejectsForgedSignature() {
        String token = encode(claims());
        String[] parts = token.split("\\.");
        String changed = (parts[2].charAt(0) == 'A' ? "B" : "A") + parts[2].substring(1);
        assertThrows(JwtException.class, () -> decoder.decode(parts[0] + "." + parts[1] + "." + changed));
    }

    private JwtClaimsSet.Builder claims() {
        return JwtClaimsSet.builder().issuer("http://localhost:8085").subject("1001")
                .audience(List.of("submission-service")).issuedAt(Instant.now().minusSeconds(300))
                .expiresAt(Instant.now().plusSeconds(900))
                .claim("roles", List.of("EMPLOYEE")).claim("storeIds", List.of(1));
    }

    private String encode(JwtClaimsSet.Builder claims) {
        return encoder.encode(JwtEncoderParameters.from(claims.build())).getTokenValue();
    }
}
