package vn.edu.fpt.paspm.user;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.auth.AuthSessionService;
import vn.edu.fpt.paspm.auth.OtpService;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.common.Contracts.CreateUser;
import vn.edu.fpt.paspm.common.Contracts.Registration;
import vn.edu.fpt.paspm.common.Contracts.RoleAssignment;
import vn.edu.fpt.paspm.common.Contracts.UpdateUser;
import vn.edu.fpt.paspm.common.Contracts.UserView;
import vn.edu.fpt.paspm.security.RateLimits;

@Service
public class AccountService {
    private final UserRepository userRepository;
    private final AuthService auth;
    private final AuthSessionService sessions;
    private final OtpService otp;
    private final RateLimits limits;

    public AccountService(
            UserRepository userRepository,
            AuthService auth,
            AuthSessionService sessions,
            OtpService otp,
            RateLimits limits) {
        this.userRepository = userRepository;
        this.auth = auth;
        this.sessions = sessions;
        this.otp = otp;
        this.limits = limits;
    }

    @Transactional
    public UserView inviteUser(CreateUser request) {
        User user = userRepository.createPendingUser(
                request.name(),
                request.email(),
                request.roleCode(),
                request.storeId(),
                null,
                "ADMIN_INVITE"
        );
        otp.issue(user);
        return user.view();
    }

    /**
     * Starts a self-registration, or starts an unfinished one again (DEC-20261225-01).
     *
     * <p>READ_COMMITTED: after waiting for the row lock, the cooldown check must see the code that a parallel
     * request has just committed. MySQL's default isolation would still show the older one.
     *
     * @return false when the e-mail belongs to an account that this flow must not touch
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean requestRegistration(String email, String ip) {
        limits.hit("register:" + ip, 10, 3600);
        var existing = userRepository.findByEmail(email);
        if (existing.isEmpty()) {
            try {
                otp.issue(userRepository.createPendingUser(null, email, "END_CUSTOMER", null, null, "SELF_REGISTER"));
                return true;
            } catch (DuplicateKeyException e) {
                // A parallel request created the row first; continue with that row.
                existing = userRepository.findByEmail(email);
            }
        }
        if (existing.isEmpty() || !isUnfinishedRegistration(existing.get())) {
            return false;
        }

        User user = userRepository.lockById(existing.get().id());
        if (!isUnfinishedRegistration(user)) {
            return false; // finished or changed while this request waited for the lock
        }

        // The e-mail must be proved again, even when an earlier code was already accepted.
        userRepository.clearEmailVerified(user.id());
        otp.reissue(user);
        return true;
    }

    private boolean isUnfinishedRegistration(User user) {
        return "PENDING_VERIFICATION".equals(user.status())
                && "SELF_REGISTER".equals(user.purpose())
                && user.name() == null
                && user.passwordHash() == null
                && !userRepository.hasExternalIdentity(user.id());
    }

    @Transactional
    public void completeRegistration(Registration request) {
        auth.validatePasswordLength(request.password());
        User user = userRepository.findByEmail(request.email())
                .orElseThrow(AccountService::verificationRequired);
        user = userRepository.lockById(user.id());
        if (!"PENDING_VERIFICATION".equals(user.status())
                || !"SELF_REGISTER".equals(user.purpose())
                || user.verifiedAt() == null
                || user.name() != null
                || user.passwordHash() != null
                || !otp.redeemRegistrationProof(user.id(), request.verificationToken())) {
            throw verificationRequired();
        }

        userRepository.completeRegistration(user.id(), request.name().trim(), auth.encodePassword(request.password()));
    }

    /** One answer for every reason: the client asks for a new code. */
    private static ApiException verificationRequired() {
        return new ApiException(400, "Email must be verified before completing registration", "VERIFICATION_REQUIRED");
    }

    @Transactional
    public UserView updateUser(int id, UpdateUser request) {
        userRepository.lockById(id);
        userRepository.updateName(id, request.name().trim());
        return userRepository.findById(id).view();
    }

    @Transactional
    public UserView changeStatus(int id, String status, int actor) {
        User user = userRepository.lockById(id);

        if (actor == id && "INACTIVE".equals(status)) {
            throw new ApiException(400, "Cannot disable your own admin account");
        }
        if ("ACTIVE".equals(status) && (user.verifiedAt() == null || user.passwordHash() == null)) {
            throw new ApiException(400, "Account must complete OTP activation first");
        }

        userRepository.updateStatus(id, status);
        sessions.revokeUserSessions(id);
        return userRepository.findById(id).view();
    }

    @Transactional
    public UserView assignRole(int id, RoleAssignment request, int actor) {
        userRepository.lockById(id);
        userRepository.validateRoleStoreScope(request.roleCode(), request.storeId());

        if (actor == id && !"SYSTEM_ADMIN".equals(request.roleCode())) {
            throw new ApiException(400, "Cannot remove your own admin access");
        }

        userRepository.updateRole(
                id,
                userRepository.findRoleId(request.roleCode()),
                request.storeId()
        );
        sessions.revokeUserSessions(id);
        return userRepository.findById(id).view();
    }
}
