package vn.edu.fpt.paspm.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.security.RateLimits;
import vn.edu.fpt.paspm.user.User;
import vn.edu.fpt.paspm.user.UserRepository;

@Service
public class OtpService {
    private static final String REGISTRATION_PROOF = "REGISTRATION_PROOF";
    private static final Duration REGISTRATION_PROOF_TTL = Duration.ofMinutes(15);

    private final UserRepository userRepository;
    private final VerificationChallengeRepository challenges;
    private final JavaMailSender mail;
    private final AuthService auth;
    private final AuthSessionService sessions;
    private final RateLimits limits;
    private final String secret;
    private final String from;
    private final long ttl;
    private final long cooldown;
    private final SecureRandom random = new SecureRandom();

    public OtpService(
            UserRepository userRepository,
            VerificationChallengeRepository challenges,
            JavaMailSender mail,
            AuthService auth,
            AuthSessionService sessions,
            RateLimits limits,
            @Value("${paspm.otp-secret}") String secret,
            @Value("${paspm.mail-from}") String from,
            @Value("${paspm.otp-ttl-seconds}") long ttl,
            @Value("${paspm.otp-cooldown-seconds}") long cooldown) {
        this.userRepository = userRepository;
        this.challenges = challenges;
        this.mail = mail;
        this.auth = auth;
        this.sessions = sessions;
        this.limits = limits;
        this.secret = secret;
        this.from = from;
        this.ttl = ttl;
        this.cooldown = cooldown;

        if (secret.getBytes(StandardCharsets.UTF_8).length < 32 || ttl < 60 || ttl > 1800 || cooldown < 30) {
            throw new IllegalStateException("Invalid OTP policy / secret");
        }
    }

    private String hash(int userId, String purpose, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String raw = userId + ":" + purpose + ":" + code;
            return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public void request(String email, String purpose, String ip) {
        limits.hit("otp-ip:" + ip, 20, 3600);
        limitCodesPerEmail(email);

        var candidate = userRepository.findByEmail(email);
        if (candidate.isEmpty()) {
            return;
        }

        User user = userRepository.lockById(candidate.get().id());
        if ("PASSWORD_RESET".equals(purpose)) {
            if (!user.active()
                    || user.passwordHash() == null
                    || isCooldownActive(user.id(), purpose, Instant.now())) {
                return;
            }
            issue(user, purpose);
            return;
        }

        if (!"PENDING_VERIFICATION".equals(user.status())
                || !purpose.equals(user.purpose())
                || user.verifiedAt() != null) {
            return;
        }

        issue(user, purpose);
    }

    public void issue(User user) {
        issue(user, user.purpose());
    }

    /** A further code for the same account counts towards the hourly e-mail limit of the resend endpoint. */
    public void reissue(User user) {
        limitCodesPerEmail(user.email());
        issue(user);
    }

    private void limitCodesPerEmail(String email) {
        limits.hit("otp-email:" + UserRepository.email(email), 5, 3600);
    }

    private boolean isCooldownActive(int userId, String purpose, Instant now) {
        return challenges.findMetadata(userId)
                .filter(challenge -> purpose.equals(challenge.purpose()))
                .map(challenge -> challenge.issuedAt().plusSeconds(cooldown).isAfter(now))
                .orElse(false);
    }

    private void issue(User user, String purpose) {
        Instant now = Instant.now();
        if (isCooldownActive(user.id(), purpose, now)) {
            throw new ApiException(429, "Wait before requesting another OTP", "OTP_COOLDOWN");
        }

        String oldHash = challenges.findMetadata(user.id())
                .filter(challenge -> purpose.equals(challenge.purpose()))
                .map(VerificationChallengeRepository.ChallengeMetadata::codeHash)
                .orElse(null);

        String code;
        do {
            code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        } while (hash(user.id(), purpose, code).equals(oldHash));

        challenges.replace(
                user.id(),
                purpose,
                hash(user.id(), purpose, code),
                now.plusSeconds(ttl),
                now
        );

        mail.send(message(user, purpose, code));
    }

    private MimeMessage message(User user, String purpose, String code) {
        OtpEmail email = OtpEmail.compose(purpose, user.name(), code, ttl);
        try {
            MimeMessage message = mail.createMimeMessage();
            // multipart/alternative: plain text first, HTML second (the client shows the last it can render)
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(user.email());
            helper.setSubject(email.subject());
            helper.setText(email.text(), email.html());
            return message;
        } catch (MessagingException e) {
            throw new MailPreparationException("Could not prepare the verification e-mail", e);
        }
    }

    /**
     * @return for an e-mail self-registration, the single-use proof that {@link #redeemRegistrationProof} requires;
     *         otherwise {@code null}
     */
    @Transactional(noRollbackFor = ApiException.class)
    public String verify(String email, String code, String purpose, String newPassword, String ip) {
        limits.hit("verify-ip:" + ip, 30, 900);

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ApiException(400, "Invalid or expired verification"));
        user = userRepository.lockById(user.id());

        var challenge = challenges.lockByUserId(user.id()).orElse(null);
        boolean eligible = "PASSWORD_RESET".equals(purpose)
                ? user.active() && user.passwordHash() != null
                : "PENDING_VERIFICATION".equals(user.status())
                        && purpose.equals(user.purpose())
                        && user.verifiedAt() == null;
        if (!eligible
                || challenge == null) {
            throw new ApiException(400, "Invalid or expired verification");
        }

        if (!purpose.equals(challenge.purpose())
                || challenge.consumed()
                || challenge.attempts() >= 5
                || !challenge.expiresAt().isAfter(Instant.now())) {
            throw new ApiException(400, "Invalid or expired verification");
        }

        if (!MessageDigest.isEqual(
                hash(user.id(), purpose, code).getBytes(StandardCharsets.UTF_8),
                challenge.codeHash().getBytes(StandardCharsets.UTF_8))) {
            challenges.incrementAttempts(user.id());
            throw new ApiException(400, "Invalid or expired verification");
        }

        String passwordHash = null;
        boolean emailOnlyRegistration = "SELF_REGISTER".equals(purpose)
                && user.name() == null
                && user.passwordHash() == null;
        if ("ADMIN_INVITE".equals(purpose) || "PASSWORD_RESET".equals(purpose)) {
            passwordHash = auth.encodePassword(newPassword);
        }

        if (emailOnlyRegistration) {
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);
            String proof = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            Instant now = Instant.now();
            challenges.consumeForProof(user.id(), hash(user.id(), REGISTRATION_PROOF, proof), now.plus(REGISTRATION_PROOF_TTL));
            userRepository.markEmailVerified(user.id(), now);
            return proof;
        }

        challenges.consume(user.id());
        if ("PASSWORD_RESET".equals(purpose)) {
            userRepository.updatePassword(user.id(), passwordHash);
            sessions.revokeUserSessions(user.id());
        } else {
            userRepository.activate(user.id(), Instant.now(), passwordHash);
        }
        return null;
    }

    /** Uses up the proof of a verified self-registration. The caller holds the lock of the user row. */
    public boolean redeemRegistrationProof(int userId, String proof) {
        var challenge = challenges.lockByUserId(userId).orElse(null);
        if (challenge == null
                || !"SELF_REGISTER".equals(challenge.purpose())
                || !challenge.consumed()
                || !challenge.expiresAt().isAfter(Instant.now())
                || !MessageDigest.isEqual(
                        hash(userId, REGISTRATION_PROOF, proof).getBytes(StandardCharsets.UTF_8),
                        challenge.codeHash().getBytes(StandardCharsets.UTF_8))) {
            return false;
        }
        challenges.delete(userId);
        return true;
    }
}
