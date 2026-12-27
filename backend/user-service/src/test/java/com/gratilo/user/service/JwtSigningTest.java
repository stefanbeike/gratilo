package com.gratilo.user.service;

import com.gratilo.user.domain.UserEntity;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class JwtSigningTest {
    @Test void usesHs256WithShortAndLongSharedSecrets() throws Exception {
        for (int length : new int[]{32, 64, 96}) {
            String secret = "x".repeat(length);
            var user = new UserEntity();user.setId(UUID.randomUUID());user.setEmail("test@example.invalid");
            String token = new JwtService(secret, 60).generateToken(user);
            var parsed = SignedJWT.parse(token);
            assertEquals("HS256", parsed.getHeader().getAlgorithm().getName());
            assertTrue(parsed.verify(new MACVerifier(secret.getBytes(StandardCharsets.UTF_8))));
            assertFalse(parsed.verify(new MACVerifier(new byte[32])));
            var claims = parsed.getJWTClaimsSet();
            assertEquals(user.getId().toString(), claims.getSubject());
            assertEquals(claims.getSubject(), claims.getStringClaim("user_id"));
            assertEquals(user.getEmail(), claims.getStringClaim("email"));
            assertEquals("gratilo-user-service", claims.getIssuer());
            assertEquals(3600000, claims.getExpirationTime().getTime() - claims.getIssueTime().getTime());
        }
    }
}
