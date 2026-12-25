package vn.edu.fpt.paspm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import vn.edu.fpt.paspm.auth.OtpMailTestSupport;
import vn.edu.fpt.paspm.user.User;
import vn.edu.fpt.paspm.user.UserRepository;

/** REG-01: an unfinished self-registration can always be started again with the same e-mail (DEC-20261225-01). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:registration_resume;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "paspm.jwt-secret=test-only-signing-key-with-at-least-thirty-two-bytes",
        "paspm.otp-secret=test-only-otp-key-with-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password="})
@AutoConfigureMockMvc
class RegistrationResumeIntegrationTest {
    private static final String PASSWORD = "TestingPassword123!";

    enum Unfinished { CODE_NEVER_ENTERED, CODE_ENTERED }

    enum Protected { ACTIVE, INACTIVE, ADMIN_INVITE, GOOGLE_PENDING, GOOGLE_VERIFIED }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper json;
    @MockitoBean JavaMailSender mail;

    private final String email = "resume-" + UUID.randomUUID() + "@example.com";
    private final String ip = "ip-" + UUID.randomUUID();
    private String proof = "none";

    @BeforeEach
    void mailSender() {
        reset(mail);
        when(mail.createMimeMessage()).thenAnswer(invocation -> OtpMailTestSupport.newMessage());
    }

    @ParameterizedTest
    @EnumSource(Unfinished.class)
    void unfinishedRegistrationContinuesWithANewCodeUntilSignIn(Unfinished stage) throws Exception {
        String oldCode = startRegistration(stage);
        int id = user().id();
        passCooldown();

        register().andExpect(status().isAccepted()).andExpect(jsonPath("$.message").value("Verification email sent"));

        User resumed = user();
        assertEquals(id, resumed.id(), "the same row is reused");
        assertEquals("END_CUSTOMER", resumed.role());
        assertNull(resumed.verifiedAt(), "the e-mail must be proved again");
        String newCode = latestCode();
        assertNotEquals(oldCode, newCode);
        complete().andExpect(status().isBadRequest());
        verifyCode(oldCode).andExpect(status().isBadRequest());

        verifyCode(newCode).andExpect(status().isOk());
        complete().andExpect(status().isOk());
        login().andExpect(status().isOk());
        register().andExpect(status().isConflict());
    }

    @ParameterizedTest
    @EnumSource(Protected.class)
    void otherAccountsStillAnswer409AndNeverChange(Protected type) throws Exception {
        createProtected(type);
        Map<String, Object> before = row();

        register().andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("Email already exists"));

        assertEquals(before, row());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM verification_challenge WHERE user_id=?", Integer.class, user().id()));
        verify(mail, never()).send(any(MimeMessage.class));
    }

    @Test
    void theMachineAccountStillAnswers409() throws Exception {
        String machine = jdbc.queryForObject("SELECT u.email FROM app_user u JOIN role r ON r.role_id=u.role_id "
                + "WHERE r.code='SYSTEM_SCHEDULER'", String.class);
        send("/register", Map.of("email", machine)).andExpect(status().isConflict());
    }

    @ParameterizedTest
    @EnumSource(Unfinished.class)
    void cooldownKeepsTheAccountAndTheLastCode(Unfinished stage) throws Exception {
        String code = startRegistration(stage);
        Map<String, Object> before = row();

        register().andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("OTP_COOLDOWN"));

        assertEquals(before, row());
        verify(mail, times(1)).send(any(MimeMessage.class));
        if (stage == Unfinished.CODE_NEVER_ENTERED) {
            verifyCode(code).andExpect(status().isOk());
        }
    }

    @ParameterizedTest
    @EnumSource(Unfinished.class)
    void mailFailureRollsBackToTheEarlierState(Unfinished stage) throws Exception {
        String code = startRegistration(stage);
        passCooldown();
        Map<String, Object> user = row();
        Map<String, Object> challenge = challenge();
        doThrow(new MailSendException("test unavailable")).when(mail).send(any(MimeMessage.class));

        register().andExpect(status().isServiceUnavailable());

        assertEquals(user, row());
        assertEquals(challenge, challenge());
        if (stage == Unfinished.CODE_NEVER_ENTERED) {
            verifyCode(code).andExpect(status().isOk());
        } else {
            doNothing().when(mail).send(any(MimeMessage.class));
            register().andExpect(status().isAccepted());
        }
    }

    @ParameterizedTest
    @EnumSource(Unfinished.class)
    void parallelRequestsForAnUnfinishedEmailSendOneCode(Unfinished stage) throws Exception {
        startRegistration(stage);
        passCooldown();
        assertOneWinner(2);
    }

    @Test
    void parallelRequestsForANewEmailSendOneCode() throws Exception {
        assertOneWinner(1);
    }

    @Test
    void ipLimitStillAppliesToUnfinishedEmails() throws Exception {
        startRegistration(Unfinished.CODE_NEVER_ENTERED);
        for (int i = 1; i < 10; i++) {
            register();
        }
        passCooldown();
        register().andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("Too many attempts; try later"))
                .andExpect(jsonPath("$.code").doesNotExist());
    }

    @Test
    void repeatedCodesShareTheHourlyLimitOfTheResendEndpoint() throws Exception {
        startRegistration(Unfinished.CODE_NEVER_ENTERED);
        for (int i = 0; i < 5; i++) {
            passCooldown();
            register().andExpect(status().isAccepted());
        }
        passCooldown();
        register().andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").doesNotExist());
        verify(mail, times(6)).send(any(MimeMessage.class));
    }

    /** The slow mail keeps the winner's transaction open, so the other request has read the row before it commits. */
    private void assertOneWinner(int mailsInTotal) throws Exception {
        doAnswer(invocation -> {
            Thread.sleep(700);
            return null;
        }).when(mail).send(any(MimeMessage.class));
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> call = () -> {
                start.await(10, TimeUnit.SECONDS);
                return register().andReturn().getResponse().getStatus();
            };
            var first = pool.submit(call);
            var second = pool.submit(call);
            start.countDown();
            assertEquals(List.of(202, 429),
                    Stream.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)).sorted().toList());
        } finally {
            pool.shutdownNow();
        }
        verify(mail, times(mailsInTotal)).send(any(MimeMessage.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE email=?", Integer.class, email));
        verifyCode(latestCode()).andExpect(status().isOk());
        complete().andExpect(status().isOk());
        login().andExpect(status().isOk());
    }

    private String startRegistration(Unfinished stage) throws Exception {
        register().andExpect(status().isAccepted());
        String code = latestCode();
        if (stage == Unfinished.CODE_ENTERED) {
            verifyCode(code).andExpect(status().isOk());
            assertNotNull(user().verifiedAt());
        }
        return code;
    }

    private void createProtected(Protected type) {
        boolean google = type == Protected.GOOGLE_PENDING || type == Protected.GOOGLE_VERIFIED;
        boolean invite = type == Protected.ADMIN_INVITE;
        User user = users.createPendingUser("Existing", email, invite ? "SYSTEM_ADMIN" : "END_CUSTOMER", null,
                google || invite ? null : passwords.encode(PASSWORD), invite ? "ADMIN_INVITE" : "SELF_REGISTER");
        if (google) {
            jdbc.update("INSERT INTO external_identity(user_id,provider,provider_subject) VALUES(?,'GOOGLE',?)", user.id(), email);
        }
        if (type != Protected.GOOGLE_PENDING && !invite) {
            jdbc.update("UPDATE app_user SET status=?,email_verified_at=? WHERE user_id=?",
                    type == Protected.INACTIVE ? "INACTIVE" : "ACTIVE", Timestamp.from(Instant.now()), user.id());
        }
        if (type == Protected.GOOGLE_PENDING) {
            // Even without a name, the linked identity alone protects the account.
            jdbc.update("UPDATE app_user SET name=NULL WHERE user_id=?", user.id());
        }
    }

    private User user() {
        return users.findByEmail(email).orElseThrow();
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM app_user WHERE email=?", email);
    }

    private Map<String, Object> challenge() {
        return jdbc.queryForMap("SELECT * FROM verification_challenge WHERE user_id=?", user().id());
    }

    private void passCooldown() {
        jdbc.update("UPDATE verification_challenge SET issued_at=? WHERE user_id=?",
                Timestamp.from(Instant.now().minusSeconds(120)), user().id());
    }

    private ResultActions send(String path, Map<String, String> body) throws Exception {
        return mvc.perform(post("/api/auth" + path).contentType("application/json").content(json.writeValueAsString(body))
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                }));
    }

    private ResultActions register() throws Exception {
        return send("/register", Map.of("email", email));
    }

    private ResultActions verifyCode(String code) throws Exception {
        return send("/otp/verify", Map.of("email", email, "otp", code)).andDo(result -> {
            String token = json.readTree(result.getResponse().getContentAsString()).path("verificationToken").asText();
            if (!token.isEmpty()) {
                proof = token;
            }
        });
    }

    private ResultActions complete() throws Exception {
        return send("/register/complete", Map.of("email", email, "name", "Customer", "password", PASSWORD,
                "verificationToken", proof));
    }

    private ResultActions login() throws Exception {
        return send("/login", Map.of("email", email, "password", PASSWORD));
    }

    private String latestCode() throws Exception {
        var captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail, atLeastOnce()).send(captor.capture());
        captor.getValue().saveChanges();
        return OtpMailTestSupport.code(captor.getValue());
    }
}
