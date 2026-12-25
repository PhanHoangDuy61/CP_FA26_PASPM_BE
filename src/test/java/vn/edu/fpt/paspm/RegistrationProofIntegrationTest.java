package vn.edu.fpt.paspm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import vn.edu.fpt.paspm.auth.OtpMailTestSupport;
import vn.edu.fpt.paspm.user.User;
import vn.edu.fpt.paspm.user.UserRepository;

/** Completing a self-registration requires the proof returned by the verification step (DEC-20261225-02). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:registration_proof;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "paspm.jwt-secret=test-only-signing-key-with-at-least-thirty-two-bytes",
        "paspm.otp-secret=test-only-otp-key-with-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password="})
@AutoConfigureMockMvc
class RegistrationProofIntegrationTest {
    private static final String PASSWORD = "TestingPassword123!";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired ObjectMapper json;
    @MockitoBean JavaMailSender mail;

    private final String email = "proof-" + UUID.randomUUID() + "@example.com";

    @BeforeEach
    void mailSender() {
        reset(mail);
        when(mail.createMimeMessage()).thenAnswer(invocation -> OtpMailTestSupport.newMessage());
    }

    @Test
    void theProofCompletesTheRegistrationOnce() throws Exception {
        String token = verified(email);

        complete(email, token).andExpect(status().isOk());

        assertTrue(user(email).active());
        send("/login", Map.of("email", email, "password", PASSWORD)).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM verification_challenge WHERE user_id=?",
                Integer.class, user(email).id()), "the proof is gone after use");
        assertRefused(complete(email, token));
    }

    /** The account state is put back on purpose: the used proof itself must be worthless, not only the account closed. */
    @Test
    void aUsedProofStaysRefusedEvenWhenTheAccountIsPendingAgain() throws Exception {
        String token = verified(email);
        complete(email, token).andExpect(status().isOk());
        jdbc.update("UPDATE app_user SET status='PENDING_VERIFICATION',name=NULL,password_hash=NULL WHERE email=?", email);

        assertRefused(complete(email, token));
    }

    @Test
    void aMissingProofIsRefused() throws Exception {
        verified(email);

        send("/register/complete", Map.of("email", email, "name", "Customer", "password", PASSWORD))
                .andExpect(status().isBadRequest());
        complete(email, " ").andExpect(status().isBadRequest());

        assertUntouched(email);
    }

    @Test
    void aWrongProofIsRefusedAndTheRightOneStillWorks() throws Exception {
        String token = verified(email);

        assertRefused(complete(email, "A".repeat(token.length())));
        assertUntouched(email);

        complete(email, token).andExpect(status().isOk());
    }

    @Test
    void theCodeItselfAndTheStoredHashAreNotAProof() throws Exception {
        String token = verified(email);

        assertRefused(complete(email, latestCode()));
        String stored = challengeHash(email);
        assertNotEquals(token, stored);
        assertRefused(complete(email, stored));
        assertUntouched(email);
    }

    @Test
    void anExpiredProofIsRefused() throws Exception {
        String token = verified(email);
        Instant expiresAt = jdbc.queryForObject("SELECT expires_at FROM verification_challenge WHERE user_id=?",
                Timestamp.class, user(email).id()).toInstant();
        assertTrue(expiresAt.isAfter(Instant.now().plusSeconds(10 * 60)), "enough time to fill in the form");
        assertTrue(expiresAt.isBefore(Instant.now().plusSeconds(16 * 60)), "short-lived");
        jdbc.update("UPDATE verification_challenge SET expires_at=? WHERE user_id=?",
                Timestamp.from(Instant.now().minusSeconds(5)), user(email).id());

        assertRefused(complete(email, token));
        assertUntouched(email);
    }

    @Test
    void theProofOfAnotherAccountIsRefused() throws Exception {
        String other = "other-" + UUID.randomUUID() + "@example.com";
        String mine = verified(email);
        String theirs = verified(other);

        assertRefused(complete(email, theirs));
        assertRefused(complete(other, mine));
        assertUntouched(email);
        assertUntouched(other);

        complete(email, mine).andExpect(status().isOk());
        complete(other, theirs).andExpect(status().isOk());
    }

    @Test
    void aNewCodeCancelsTheProof() throws Exception {
        String old = verified(email);
        passCooldown(email);
        send("/register", Map.of("email", email)).andExpect(status().isAccepted());

        assertRefused(complete(email, old));

        String fresh = verifyLatestCode(email);
        assertNotEquals(old, fresh);
        assertRefused(complete(email, old));
        complete(email, fresh).andExpect(status().isOk());
    }

    @Test
    void theCooldownStillAppliesAfterTheCodeWasAccepted() throws Exception {
        String token = verified(email);

        send("/register", Map.of("email", email)).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("OTP_COOLDOWN"));

        complete(email, token).andExpect(status().isOk());
    }

    @Test
    void theAcceptedCodeCannotGiveASecondProof() throws Exception {
        verified(email);
        send("/otp/verify", Map.of("email", email, "otp", latestCode())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.verificationToken").doesNotExist());
    }

    /** A Google registration ends at the verification step, so there is nothing to prove afterwards. */
    @Test
    void accountsWithoutASetupStepGetNoProof() throws Exception {
        send("/register", Map.of("email", email)).andExpect(status().isAccepted());
        jdbc.update("UPDATE app_user SET name='From Google' WHERE email=?", email);

        send("/otp/verify", Map.of("email", email, "otp", latestCode())).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Account verified"))
                .andExpect(jsonPath("$.verificationToken").doesNotExist());
        assertTrue(user(email).active());
    }

    @Test
    void parallelRequestsWithOneProofCompleteOnce() throws Exception {
        String token = verified(email);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> call = () -> {
                start.await(10, TimeUnit.SECONDS);
                return complete(email, token).andReturn().getResponse().getStatus();
            };
            var first = pool.submit(call);
            var second = pool.submit(call);
            start.countDown();
            assertEquals(List.of(200, 400),
                    Stream.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)).sorted().toList());
        } finally {
            pool.shutdownNow();
        }
    }

    private String verified(String address) throws Exception {
        send("/register", Map.of("email", address)).andExpect(status().isAccepted());
        return verifyLatestCode(address);
    }

    private String verifyLatestCode(String address) throws Exception {
        String body = send("/otp/verify", Map.of("email", address, "otp", latestCode()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = json.readTree(body).path("verificationToken").asText();
        assertTrue(token.length() >= 40, "a long random value");
        assertFalse(challengeHash(address).contains(token), "only a hash is stored");
        return token;
    }

    private void assertRefused(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VERIFICATION_REQUIRED"));
    }

    private void assertUntouched(String address) {
        User user = user(address);
        assertEquals("PENDING_VERIFICATION", user.status());
        assertEquals(null, user.name());
        assertEquals(null, user.passwordHash());
    }

    private User user(String address) {
        return users.findByEmail(address).orElseThrow();
    }

    private String challengeHash(String address) {
        return jdbc.queryForObject("SELECT code_hash FROM verification_challenge WHERE user_id=?", String.class, user(address).id());
    }

    private void passCooldown(String address) {
        jdbc.update("UPDATE verification_challenge SET issued_at=? WHERE user_id=?",
                Timestamp.from(Instant.now().minusSeconds(120)), user(address).id());
    }

    private ResultActions complete(String address, String token) throws Exception {
        var body = new HashMap<>(Map.of("email", address, "name", "Customer", "password", PASSWORD));
        body.put("verificationToken", token);
        return send("/register/complete", body);
    }

    private ResultActions send(String path, Map<String, String> body) throws Exception {
        String ip = "ip-" + UUID.randomUUID();
        return mvc.perform(post("/api/auth" + path).contentType("application/json").content(json.writeValueAsString(body))
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                }));
    }

    private String latestCode() throws Exception {
        var captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail, atLeastOnce()).send(captor.capture());
        captor.getValue().saveChanges();
        return OtpMailTestSupport.code(captor.getValue());
    }
}
