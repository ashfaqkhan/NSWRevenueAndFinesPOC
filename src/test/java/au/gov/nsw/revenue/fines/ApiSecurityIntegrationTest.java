package au.gov.nsw.revenue.fines;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "fines.security.issuer=https://issuer.example",
        "fines.security.jwk-set-uri=https://issuer.example/keys",
        "fines.security.audience=fines-api"
})
@AutoConfigureMockMvc
@Import(ApiSecurityIntegrationTest.Keys.class)
@Transactional
class ApiSecurityIntegrationTest {
    private static final String ISSUER = "https://issuer.example";
    private static final String AUDIENCE = "fines-api";
    private static final RSAKey KEY = key();
    private static final RSAKey OTHER_KEY = key();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    private UUID fineId;
    private UUID reviewId;

    @BeforeEach
    void fixtures() {
        fineId = UUID.randomUUID();
        reviewId = UUID.randomUUID();
        jdbc.update("""
                insert into fines (id, fine_number, person_id, offence_code, description, original_amount,
                    outstanding_amount, currency, issued_date, due_date, status, created_at, updated_at, version)
                values (?, ?, 'citizen-a', 'speed', 'Fine', 100, 100, 'AUD',
                    current_date, current_date, 'ISSUED', current_timestamp, current_timestamp, 0)
                """, fineId, fineId.toString());
        jdbc.update("""
                insert into fine_reviews (id, review_number, fine_id, applicant_id, reason, status,
                    submitted_at, assigned_officer_id, version)
                values (?, ?, ?, 'citizen-a', 'reason', 'SUBMITTED', current_timestamp, 'officer-a', 0)
                """, reviewId, reviewId.toString(), fineId);
    }

    @Test
    void anonymousRequestsReceive401() throws Exception {
        mvc.perform(get("/api/fines/" + fineId)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/reviews/" + reviewId + "/decision")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/reviews/" + reviewId + "/assignment")).andExpect(status().isUnauthorized());
    }

    @Test
    void citizenCannotReadSubmitReviewOrRequestPaymentForAnotherCitizensFine() throws Exception {
        String token = token("citizen-b", "CITIZEN");
        mvc.perform(get("/api/fines/" + fineId).header("Authorization", token))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/fines/" + fineId + "/reviews").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"reason\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/fines/" + fineId + "/payments").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":10,\"currency\":\"AUD\",\"idempotencyKey\":\"payment-1\"}"))
                .andExpect(status().isNotFound());
        assertEquals(0, jdbc.queryForObject("select count(*) from payments", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from fine_reviews", Integer.class));
        mvc.perform(get("/api/fines/" + fineId).header("Authorization", token("' OR '1'='1", "CITIZEN")))
                .andExpect(status().isNotFound());
    }

    @Test
    void citizenCanAccessOwnFineAndRequestPendingPayment() throws Exception {
        String token = token("citizen-a", "CITIZEN");
        mvc.perform(get("/api/fines/" + fineId).header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(post("/api/fines/" + fineId + "/reviews").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"reason\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/fines/" + fineId + "/payments").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":10,\"currency\":\"AUD\",\"idempotencyKey\":\"payment-1\"}"))
                .andExpect(status().isAccepted());
        assertEquals("PENDING", jdbc.queryForObject("select status from payments", String.class));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from fines where outstanding_amount <> 100", Integer.class));
        mvc.perform(post("/api/fines/" + fineId + "/payments").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":10,\"currency\":\"AUD\",\"idempotencyKey\":\"payment-1\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void citizensCannotDecideReviews() throws Exception {
        mvc.perform(post("/api/reviews/" + reviewId + "/decision")
                .header("Authorization", token("citizen-a", "CITIZEN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"APPROVED\",\"reason\":\"reason\"}"))
                .andExpect(status().isForbidden());
        assertEquals("SUBMITTED", reviewStatus());
    }

    @Test
    void onlyAssignedOfficerCanDecideAndDecisionIsFinal() throws Exception {
        String body = "{\"decision\":\"APPROVED\",\"reason\":\"reason\"}";
        mvc.perform(post("/api/reviews/" + reviewId + "/decision")
                .header("Authorization", token("officer-b", "REVIEW_OFFICER"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNotFound());
        mvc.perform(post("/api/reviews/" + reviewId + "/decision")
                .header("Authorization", token("officer-a", "REVIEW_OFFICER"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNoContent());
        assertEquals("APPROVED", reviewStatus());
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_events where action = 'REVIEW_DECIDED' and actor_id = ?",
                Integer.class, "officer-a"));
        mvc.perform(post("/api/reviews/" + reviewId + "/decision")
                .header("Authorization", token("officer-a", "REVIEW_OFFICER"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNotFound());
    }

    @Test
    void assignedOfficerCannotDecideOwnReview() throws Exception {
        jdbc.update("update fine_reviews set assigned_officer_id = 'citizen-a' where id = ?", reviewId);
        mvc.perform(post("/api/reviews/" + reviewId + "/decision")
                .header("Authorization", token("citizen-a", "REVIEW_OFFICER"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"APPROVED\",\"reason\":\"reason\"}"))
                .andExpect(status().isNotFound());
        assertEquals("SUBMITTED", reviewStatus());
    }

    @Test
    void administrationRequiresAdminRole() throws Exception {
        String path = "/api/admin/reviews/" + reviewId + "/assignment";
        String body = "{\"officerId\":\"officer-b\"}";
        for (String role : List.of("CITIZEN", "REVIEW_OFFICER")) {
            mvc.perform(post(path).header("Authorization", token("user", role))
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        }
        mvc.perform(post(path).header("Authorization", token("admin", "ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNoContent());
        mvc.perform(post("/api/reviews/" + reviewId + "/decision")
                .header("Authorization", token("officer-b", "REVIEW_OFFICER"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"REJECTED\",\"reason\":\"reason\"}"))
                .andExpect(status().isNoContent());
        assertEquals("REJECTED", reviewStatus());
    }

    @Test
    void jwtSignatureIssuerAudienceExpiryAndSubjectAreEnforced() throws Exception {
        Instant now = Instant.now();
        for (String invalid : List.of(
                signed(claims("citizen-a", ISSUER, AUDIENCE, now.plusSeconds(300)), OTHER_KEY),
                signed(claims("citizen-a", "https://wrong.example", AUDIENCE, now.plusSeconds(300)), KEY),
                signed(claims("citizen-a", ISSUER, "wrong-audience", now.plusSeconds(300)), KEY),
                signed(claims("citizen-a", ISSUER, AUDIENCE, now.minusSeconds(120)), KEY),
                signed(claims("citizen-a", ISSUER, AUDIENCE, null), KEY),
                signed(claims("", ISSUER, AUDIENCE, now.plusSeconds(300)), KEY),
                signed(new JWTClaimsSet.Builder(claims("citizen-a", ISSUER, AUDIENCE, now.plusSeconds(300)))
                        .notBeforeTime(Date.from(now.plusSeconds(300))).build(), KEY),
                "not-a-jwt")) {
            mvc.perform(get("/api/fines/" + fineId).header("Authorization", "Bearer " + invalid))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void jwtConfigurationRequiresSecureUrlsAndAudience() {
        SecurityConfiguration config = new SecurityConfiguration();
        assertThrows(IllegalArgumentException.class,
                () -> config.jwtDecoder("http://issuer.example", "https://issuer.example/keys", AUDIENCE));
        assertThrows(IllegalArgumentException.class,
                () -> config.jwtDecoder(ISSUER, "http://issuer.example/keys", AUDIENCE));
        assertThrows(IllegalArgumentException.class,
                () -> config.jwtDecoder(ISSUER, "https://issuer.example/keys", " "));
    }

    @Test
    void unknownRolesAndScopesDoNotGrantAccess() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder(claims("citizen-a", ISSUER, AUDIENCE,
                Instant.now().plusSeconds(300))).claim("roles", List.of("ROLE_ADMIN"))
                .claim("scope", "ADMIN").build();
        mvc.perform(post("/api/admin/reviews/" + reviewId + "/assignment")
                .header("Authorization", "Bearer " + signed(claims, KEY))
                .contentType(MediaType.APPLICATION_JSON).content("{\"officerId\":\"officer-b\"}"))
                .andExpect(status().isForbidden());
    }

    private String reviewStatus() {
        return jdbc.queryForObject("select status from fine_reviews where id = ?", String.class, reviewId);
    }

    private static String token(String subject, String role) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder(claims(subject, ISSUER, AUDIENCE,
                Instant.now().plusSeconds(300))).claim("roles", List.of(role)).build();
        return "Bearer " + signed(claims, KEY);
    }

    private static JWTClaimsSet claims(String subject, String issuer, String audience, Instant expires) {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder().subject(subject).issuer(issuer)
                .audience(audience).issueTime(new Date());
        if (expires != null) {
            builder.expirationTime(Date.from(expires));
        }
        return builder.build();
    }

    private static String signed(JWTClaimsSet claims, RSAKey key) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).generate();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @TestConfiguration
    static class Keys {
        @Bean
        @Primary
        JwtDecoder testJwtDecoder() throws Exception {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(SecurityConfiguration.jwtValidator(ISSUER, AUDIENCE));
            return decoder;
        }
    }
}
